/*
 * rootscan — native non-blocking connect() TCP port scanner (JNI).
 *
 * Why native: hundreds of simultaneous non-blocking sockets with poll(2)
 * in C are dramatically faster and lower-overhead than equivalent Java
 * socket code: single tight loop, zero GC pressure, raw fd control.
 *
 * Method: full non-blocking connect() completion scan — the same technique
 * as nmap's connect scan. Open ports complete the TCP handshake; closed
 * ports answer RST; filtered ports time out. No raw packet injection is
 * needed, so it works on any reachable target; root lets the caller run
 * this with elevated scheduling priority.
 *
 * Output: JSON array of {"port":N,"state":"open","banner":"..."} for the
 * Kotlin layer. Banner grab: open sockets first wait briefly for the peer
 * to greet (SSH, FTP, SMTP banners), else send a generic HTTP probe.
 */
#define _GNU_SOURCE
#include "common.h"

#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#define MAX_FDS      4096   /* concurrent in-flight connects */
#define CONNECT_MS   1200    /* per-round poll timeout        */
#define BANNER_MS    600     /* banner read timeout           */
#define PROBE        "GET / HTTP/1.0\r\n\r\n"
#define BANNER_CAP   256     /* max banner bytes recorded     */

typedef struct {
    int fd;
    int port;
} slot_t;

static size_t grab_banner(int fd, char *buf, size_t cap);

/* Called from JNI: returns a JSON array string (caller frees with free()). */
char *rootscan_tcp(const char *host, int port_lo, int port_hi, int n_ports_only)
{
    struct sockaddr_in sa;
    memset(&sa, 0, sizeof sa);
    sa.sin_family = AF_INET;
    if (inet_pton(AF_INET, host, &sa.sin_addr) != 1)
        return strdup("{\"error\":\"invalid IPv4 address\"}");

    sbuf_t out;
    sbuf_init(&out);
    sbuf_append(&out, "[");

    slot_t *slots = (slot_t *)malloc(sizeof(slot_t) * MAX_FDS);
    if (!slots) { sbuf_free(&out); return strdup("{\"error\":\"out of memory\"}"); }
    int nslots = 0;
    int port = port_lo;

    while (port <= port_hi || nslots > 0) {
        /* Refill the window with new non-blocking connects. */
        while (port <= port_hi && nslots < MAX_FDS) {
            int fd = socket(AF_INET, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
            if (fd < 0) { port++; continue; }
            int one = 1;
            setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
            sa.sin_port = htons((uint16_t)port);
            connect(fd, (struct sockaddr *)&sa, sizeof sa);
            /* EINPROGRESS is expected for pending connects. */
            slots[nslots].fd = fd;
            slots[nslots].port = port;
            nslots++;
            port++;
        }

        struct pollfd *pfds = (struct pollfd *)malloc(sizeof(struct pollfd) * (size_t)(nslots > 0 ? nslots : 1));
        if (!pfds) {
            for (int i = 0; i < nslots; i++) close(slots[i].fd);
            free(slots);
            sbuf_free(&out);
            return strdup("{\"error\":\"out of memory\"}");
        }
        for (int i = 0; i < nslots; i++) {
            pfds[i].fd = slots[i].fd;
            pfds[i].events = POLLOUT;
            pfds[i].revents = 0;
        }

        int ready = poll(pfds, (nfds_t)nslots, CONNECT_MS);
        if (ready < 0 && errno == EINTR) { free(pfds); continue; }
        if (ready < 0) { free(pfds); break; }

        int kept = 0;
        if (ready == 0) {
            /* Round timed out: every unfinished connect is "filtered". */
            for (int i = 0; i < nslots; i++) close(slots[i].fd);
            nslots = 0;
        } else {
            for (int i = 0; i < nslots; i++) {
                slot_t s = slots[i];
                if (!(pfds[i].revents & (POLLOUT | POLLERR | POLLHUP | POLLNVAL))) {
                    /* Still in flight — keep for the next round. */
                    slots[kept++] = s;
                    continue;
                }
                int err = 0;
                socklen_t el = sizeof err;
                getsockopt(s.fd, SOL_SOCKET, SO_ERROR, &err, &el);
                if (err == 0) {
                    char banner[BANNER_CAP];
                    size_t blen = 0;
                    if (!n_ports_only)
                        blen = grab_banner(s.fd, banner, sizeof banner);
                    if (out.len > 1) sbuf_append(&out, ",");
                    sbuf_appendf(&out, "{\"port\":%d,\"state\":\"open\",", s.port);
                    if (blen > 0) {
                        sbuf_append(&out, "\"banner\":");
                        sbuf_json_str(&out, banner);
                        sbuf_append(&out, "}");
                    } else {
                        sbuf_append(&out, "\"banner\":\"\"}");
                    }
                }
                /* err != 0 => RST/UNREACH: closed or filtered; not reported. */
                close(s.fd);
            }
            nslots = kept;
        }
        free(pfds);
    }

    free(slots);
    sbuf_append(&out, "]");
    if (out.oom) { sbuf_free(&out); return strdup("{\"error\":\"out of memory\"}"); }
    return out.data; /* ownership moves to caller */
}

/* Wait briefly for the peer to greet, else send a generic HTTP probe and
 * read whatever comes back. Returns bytes stored. */
static size_t grab_banner(int fd, char *buf, size_t cap)
{
    struct pollfd p = { .fd = fd, .events = POLLIN, .revents = 0 };
    size_t got = 0;
    if (poll(&p, 1, BANNER_MS / 2) > 0 && (p.revents & POLLIN)) {
        ssize_t n = recv(fd, buf, cap - 1, 0);
        if (n > 0) got = (size_t)n;
    }
    if (got == 0) {
        if (send(fd, PROBE, sizeof PROBE - 1, MSG_NOSIGNAL) > 0) {
            if (poll(&p, 1, BANNER_MS / 2) > 0 && (p.revents & POLLIN)) {
                ssize_t n = recv(fd, buf, cap - 1, 0);
                if (n > 0) got = (size_t)n;
            }
        }
    }
    if (got > 0) {
        size_t end = got < cap - 1 ? got : cap - 1;
        for (size_t i = 0; i < end; i++) {
            unsigned char c = (unsigned char)buf[i];
            if ((c < 0x20 && c != '\t') || c == 0x7f) buf[i] = ' ';
        }
        buf[end] = '\0';
        char *nl = strchr(buf, '\n'); /* compact one-line banner */
        if (nl) *nl = '\0';
        return strlen(buf);
    }
    buf[0] = '\0';
    return 0;
}
