/*
 * rscap — root-side AF_PACKET capture -> pcap file (standalone executable).
 *
 * Packaged as a shared library (librscap.so) so the Android Gradle Plugin
 * ships it inside the APK's jniLibs dir automatically; at runtime we copy
 * it to app storage, chmod +x, and run it as root:
 *
 *   su -c "<appdir>/bin/rscap --iface wlan0 --snap 65535 \
 *          --filter 'tcp or udp' --out /path/capture.pcap --limit-mb 512"
 *
 * Why AF_PACKET: it is the lowest userspace-visible point of the kernel
 * network stack — every frame seen by the interface (in and out) is
 * delivered to us at layer 2 with the original bytes. The filter is a
 * hand-rolled BPF-like expression subset (tcp/udp/icmp/arp/host/port with
 * 'not' negation, AND semantics), evaluated per-packet in C; anything
 * more complex belongs in Wireshark post-mortem.
 *
 * Exits 0 on clean stop (signal or limit reached), 1 usage error,
 * 2 runtime failure (root not granted, interface missing).
 */
#define _GNU_SOURCE
#include "common.h"

#include <arpa/inet.h>
#include <errno.h>
#include <getopt.h>
#include <linux/if_ether.h>
#include <linux/if_packet.h>
#include <linux/ip.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

/* if_nametoindex / htons */
#include <net/if.h>
#include <netinet/in.h>

static volatile sig_atomic_t g_stop = 0;
static void on_sig(int sig) { (void)sig; g_stop = 1; }

/* getopt_long flag target must have static storage duration. */
static int g_promisc;

/* ---- BPF-like filter subset ---- */
#define F_TCP  0x01
#define F_UDP  0x02
#define F_ICMP 0x04
#define F_ARP  0x08

typedef struct {
    unsigned proto_mask;   /* protocol bits that must match (0 = all) */
    unsigned proto_want;
    uint32_t host;         /* host filter in network order; 0 = any */
    uint16_t port;         /* port filter in host order; 0 = any */
} filt_t;

static int filt_allows(const filt_t *f, const unsigned char *pkt, size_t len)
{
    if (f->proto_mask == 0 && f->host == 0 && f->port == 0) return 1;

    if (len < sizeof(struct ethhdr)) return 0;
    const struct ethhdr *eth = (const struct ethhdr *)pkt;
    uint16_t ethertype = ntohs(eth->h_proto);

    if (ethertype == ETH_P_ARP)
        return (f->proto_mask & F_ARP) && (f->proto_want & F_ARP);

    if (ethertype != ETH_P_IP) return 0;

    if (len < sizeof(struct ethhdr) + sizeof(struct iphdr)) return 0;
    const struct iphdr *ip = (const struct iphdr *)(pkt + sizeof(struct ethhdr));

    unsigned proto_bit = 0;
    switch (ip->protocol) {
    case IPPROTO_TCP:  proto_bit = F_TCP;  break;
    case IPPROTO_UDP:  proto_bit = F_UDP;  break;
    case IPPROTO_ICMP: proto_bit = F_ICMP; break;
    default:           proto_bit = 0;      break;
    }
    if (f->proto_mask && !(f->proto_want & proto_bit)) return 0;

    if (f->host && ip->saddr != f->host && ip->daddr != f->host) return 0;

    if (f->port) {
        const unsigned char *l4 = pkt + sizeof(struct ethhdr) + (size_t)(ip->ihl * 4);
        size_t l4_len = len - sizeof(struct ethhdr) - (size_t)(ip->ihl * 4);
        /* TCP and UDP share the same first-4-bytes layout (sport, dport). */
        if ((proto_bit == F_TCP || proto_bit == F_UDP) && l4_len >= 4) {
            uint16_t sp = ntohs(*(const uint16_t *)(const void *)l4);
            uint16_t dp = ntohs(*(const uint16_t *)(const void *)(l4 + 2));
            if (sp != f->port && dp != f->port) return 0;
        } else {
            return 0;
        }
    }
    return 1;
}

static long parse_size_arg(const char *s)
{
    char *end = NULL;
    long v = strtol(s, &end, 10);
    if (!end || end == s) return -1;
    if (end[0] == 'M' || end[0] == 'm') v *= 1024 * 1024;
    else if (end[0] == 'K' || end[0] == 'k') v *= 1024;
    return v;
}

static void usage(const char *p)
{
    fprintf(stderr,
        "Usage: %s --iface IFACE --out FILE [options]\n"
        "  --iface IFACE     capture interface (e.g. wlan0, eth0, rmnet_data0)\n"
        "  --out FILE        output pcap path\n"
        "  --snap N          snap length bytes (default 65535)\n"
        "  --filter EXPR     protocol filter: tcp, udp, icmp, arp, host A.B.C.D,\n"
        "                    port N; 'not' negates the next token; tokens are ANDed\n"
        "  --limit-mb N      stop after N MiB written (default 512)\n"
        "  --limit-pkt N     stop after N packets\n"
        "  --promisc         set the interface promiscuous (see LAN traffic)\n"
        "  --timeout-ms N    poll timeout (default 1000)\n",
        p);
}

/* Returns 0 on success, nonzero on bad token. */
static int filt_token(filt_t *f, const char *tok, char **rest)
{
    if (strcmp(tok, "tcp") == 0 || strcmp(tok, "udp") == 0 ||
        strcmp(tok, "icmp") == 0 || strcmp(tok, "arp") == 0) {
        unsigned bit = strcmp(tok, "tcp") == 0 ? F_TCP
                     : strcmp(tok, "udp") == 0 ? F_UDP
                     : strcmp(tok, "icmp") == 0 ? F_ICMP : F_ARP;
        f->proto_mask |= bit;
        f->proto_want |= bit;
        return 0;
    }
    if (strcmp(tok, "host") == 0) {
        char *val = strtok_r(NULL, " \t,", rest);
        if (!val) return 1;
        uint32_t h = inet_addr(val);
        if (h == INADDR_NONE) return 1;
        f->host = h;
        return 0;
    }
    if (strcmp(tok, "port") == 0) {
        char *val = strtok_r(NULL, " \t,", rest);
        if (!val) return 1;
        long p = strtol(val, NULL, 10);
        if (p < 1 || p > 65535) return 1;
        f->port = (uint16_t)p;
        return 0;
    }
    if (strcmp(tok, "all") == 0 || strcmp(tok, "any") == 0) return 0;
    return 1; /* unknown token */
}

/* Apply 'not' to the most recently parsed protocol token by removing it
 * from the want set while keeping it in the mask. */
static void negate_last(filt_t *f, const char *last_tok)
{
    if (!last_tok) return;
    if (strcmp(last_tok, "tcp") == 0)  { f->proto_want &= ~F_TCP;  f->proto_mask |= F_TCP; }
    if (strcmp(last_tok, "udp") == 0)  { f->proto_want &= ~F_UDP;  f->proto_mask |= F_UDP; }
    if (strcmp(last_tok, "icmp") == 0) { f->proto_want &= ~F_ICMP; f->proto_mask |= F_ICMP; }
    if (strcmp(last_tok, "arp") == 0)  { f->proto_want &= ~F_ARP;  f->proto_mask |= F_ARP; }
}

int main(int argc, char **argv)
{
    const char *iface = NULL, *out_path = NULL, *filter_str = NULL;
    int snap = 65535, timeout_ms = 1000;
    long limit_bytes = 512L * 1024 * 1024;
    long long limit_pkt = 0;

    static const struct option longopts[] = {
        {"iface",      required_argument, 0, 'i'},
        {"out",        required_argument, 0, 'o'},
        {"snap",       required_argument, 0, 's'},
        {"filter",     required_argument, 0, 'f'},
        {"limit-mb",   required_argument, 0, 'm'},
        {"limit-pkt",  required_argument, 0, 'p'},
        {"promisc",    no_argument,       &g_promisc, 1},
        {"timeout-ms", required_argument, 0, 't'},
        {"help",       no_argument,       0, 'h'},
        {0, 0, 0, 0}
    };

    int c;
    while ((c = getopt_long(argc, argv, "i:o:s:f:m:p:t:h", longopts, NULL)) != -1) {
        switch (c) {
        case 'i': iface = optarg; break;
        case 'o': out_path = optarg; break;
        case 's': snap = atoi(optarg); break;
        case 'f': filter_str = optarg; break;
        case 'm': limit_bytes = parse_size_arg(optarg); break;
        case 'p': limit_pkt = atoll(optarg); break;
        case 't': timeout_ms = atoi(optarg); break;
        case 'h': usage(argv[0]); return 0;
        case 0:   break;
        default:  usage(argv[0]); return 1;
        }
    }
    if (!iface || !out_path || snap < 64) { usage(argv[0]); return 1; }

    /* Parse the filter expression (AND semantics; 'not' negates protocol tokens). */
    filt_t filt;
    memset(&filt, 0, sizeof filt);
    if (filter_str && *filter_str) {
        char tmp[256];
        strncpy(tmp, filter_str, sizeof tmp - 1);
        tmp[sizeof tmp - 1] = '\0';
        char *saveptr = NULL, *last_tok = NULL;
        int pending_not = 0;
        for (char *tok = strtok_r(tmp, " \t,", &saveptr); tok;
             tok = strtok_r(NULL, " \t,", &saveptr)) {
            if (strcmp(tok, "not") == 0 || strcmp(tok, "!") == 0) {
                if (last_tok) negate_last(&filt, last_tok);
                else pending_not = 1;
                continue;
            }
            if (filt_token(&filt, tok, &saveptr) != 0) {
                fprintf(stderr, "rscap: unknown filter token '%s'\n", tok);
                return 1;
            }
            if (pending_not) { negate_last(&filt, tok); pending_not = 0; }
            last_tok = tok;
        }
    }

    signal(SIGINT, on_sig);
    signal(SIGTERM, on_sig);
    signal(SIGPIPE, SIG_IGN);

    int promisc = g_promisc;

    int s = socket(AF_PACKET, SOCK_RAW | SOCK_NONBLOCK | SOCK_CLOEXEC, htons(ETH_P_ALL));
    if (s < 0) {
        fprintf(stderr, "rscap: AF_PACKET socket failed: %s (are you root?)\n", strerror(errno));
        return 2;
    }

    struct sockaddr_ll ll;
    memset(&ll, 0, sizeof ll);
    ll.sll_family = AF_PACKET;
    ll.sll_protocol = htons(ETH_P_ALL);
    ll.sll_ifindex = (int)if_nametoindex(iface);
    if (ll.sll_ifindex == 0) {
        fprintf(stderr, "rscap: interface %s not found\n", iface);
        close(s);
        return 2;
    }
    if (bind(s, (struct sockaddr *)&ll, sizeof ll) < 0) {
        fprintf(stderr, "rscap: bind(%s) failed: %s\n", iface, strerror(errno));
        close(s);
        return 2;
    }

    if (promisc) {
        struct packet_mreq mr;
        memset(&mr, 0, sizeof mr);
        mr.mr_ifindex = ll.sll_ifindex;
        mr.mr_type = PACKET_MR_PROMISC;
        if (setsockopt(s, SOL_PACKET, PACKET_ADD_MEMBERSHIP, &mr, sizeof mr) < 0)
            fprintf(stderr, "rscap: promiscuous mode failed: %s (continuing)\n", strerror(errno));
    }

    FILE *out = fopen(out_path, "wb");
    if (!out) {
        fprintf(stderr, "rscap: cannot open %s: %s\n", out_path, strerror(errno));
        close(s);
        return 2;
    }

    pcap_g_hdr_t g;
    memset(&g, 0, sizeof g);
    g.magic = PCAP_MAGIC;
    g.version_major = PCAP_VERSION_MAJOR;
    g.version_minor = PCAP_VERSION_MINOR;
    g.snaplen = (uint32_t)snap;
    g.linktype = PCAP_LINKTYPE_EN10MB;
    fwrite(&g, sizeof g, 1, out);

    unsigned char *buf = (unsigned char *)malloc((size_t)snap);
    if (!buf) { fclose(out); close(s); return 2; }

    long long packets = 0;
    long bytes_out = 0;

    fprintf(stderr, "rscap: capturing on %s snap=%d filter='%s' promisc=%d\n",
            iface, snap, filter_str ? filter_str : "(all)", promisc);

    while (!g_stop) {
        struct pollfd p = { .fd = s, .events = POLLIN, .revents = 0 };
        int pr = poll(&p, 1, timeout_ms);
        if (pr < 0) { if (errno == EINTR) continue; break; }
        if (pr == 0) continue;

        for (;;) {
            ssize_t n = recv(s, buf, (size_t)snap, 0);
            if (n < 0) {
                if (errno == EAGAIN || errno == EINTR) break;
                fprintf(stderr, "rscap: recv error: %s\n", strerror(errno));
                g_stop = 1;
                break;
            }
            if (n == 0) break;

            if (!filt_allows(&filt, buf, (size_t)n)) continue;

            struct timespec ts;
            clock_gettime(CLOCK_REALTIME, &ts);

            pcap_r_hdr_t r;
            r.ts_sec  = (uint32_t)ts.tv_sec;
            r.ts_usec = (uint32_t)(ts.tv_nsec / 1000);
            r.incl_len = (uint32_t)n;
            r.orig_len = (uint32_t)n;
            fwrite(&r, sizeof r, 1, out);
            fwrite(buf, 1, (size_t)n, out);
            packets++;
            bytes_out += (long)n + (long)sizeof r;

            if (fflush(out) != 0) g_stop = 1;
            if (limit_pkt && packets >= limit_pkt) g_stop = 1;
            if (limit_bytes && bytes_out >= limit_bytes) g_stop = 1;
            if (g_stop) break;
        }
    }

    free(buf);
    fclose(out);
    close(s);
    fprintf(stderr, "rscap: stopped after %lld packets, %ld bytes\n", packets, bytes_out);
    return 0;
}
