/*
 * procparse — native /proc and /sys readers (JNI, runs at app priority).
 *
 * Reading /proc/net/tcp, /proc/net/arp, /proc/mounts and
 * /sys/class/net/... directly from C is faster than repeated root-shell
 * `cat` calls, and for world-readable tables it does not even need root.
 * The caller uses the root path only for files that require it.
 *
 * Output: JSON documents for the Kotlin layer.
 */
#define _GNU_SOURCE
#include "common.h"

#include <dirent.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

/* ---- helpers ---- */

static int file_get_contents(const char *path, char **out)
{
    FILE *f = fopen(path, "re");
    if (!f) return -1;
    size_t cap = 1 << 16, len = 0;
    char *buf = (char *)malloc(cap);
    if (!buf) { fclose(f); return -1; }
    for (;;) {
        if (len + 4096 > cap) {
            cap *= 2;
            char *nb = (char *)realloc(buf, cap);
            if (!nb) { free(buf); fclose(f); return -1; }
            buf = nb;
        }
        size_t n = fread(buf + len, 1, 4096, f);
        len += n;
        if (n < 4096) break;
    }
    fclose(f);
    buf[len] = '\0';
    *out = buf;
    return 0;
}

static void trim(char *s)
{
    size_t n = strlen(s);
    while (n > 0 && (s[n-1] == '\n' || s[n-1] == ' ' || s[n-1] == '\t' || s[n-1] == '\r')) s[--n] = '\0';
}

/* Read a one-line whole file (e.g. /sys/class/net/wlan0/address). */
static void read_line(const char *path, char *dst, size_t dstcap)
{
    dst[0] = '\0';
    char *buf = NULL;
    if (file_get_contents(path, &buf) == 0 && buf) {
        snprintf(dst, dstcap, "%s", buf);
        trim(dst);
        free(buf);
    }
}

/* /proc/net/{tcp,tcp6} socket tables -> JSON array. Entries look like:
 * "  1: 0100007F:0035 00000000:0000 0A ..." — hex IP:port in network byte
 * order (v4) or raw 32-byte address (v6), plus state, uid, inode. */
char *procp_net_tcp_json(void)
{
    static const char *files[] = { "/proc/net/tcp", "/proc/net/tcp6" };
    sbuf_t out;
    sbuf_init(&out);
    sbuf_append(&out, "[");

    for (int fi = 0; fi < 2; fi++) {
        char *buf = NULL;
        if (file_get_contents(files[fi], &buf) != 0) { free(buf); continue; }
        int is6 = fi == 1;

        char *save = NULL;
        for (char *line = strtok_r(buf, "\n", &save); line;
             line = strtok_r(NULL, "\n", &save)) {
            if (strncmp(line, "  sl", 4) == 0) continue; /* header line */
            char sl[32], local[160], rem[160], st[16];
            unsigned long txq = 0, rxq = 0;
            int uid = 0, inode = 0;
            if (sscanf(line, "%31s %159s %159s %15s %lu:%lu %*s %d %*s %*s %d",
                       sl, local, rem, st, &txq, &rxq, &uid, &inode) < 8)
                continue;
            if (out.len > 1) sbuf_append(&out, ",");
            sbuf_appendf(&out,
                "{\"af\":\"%s\",\"local\":\"%s\",\"remote\":\"%s\",\"state\":\"%s\","
                "\"uid\":%d,\"inode\":%d}",
                is6 ? "tcp6" : "tcp", local, rem, st, uid, inode);
        }
        free(buf);
    }
    sbuf_append(&out, "]");
    if (out.oom) { sbuf_free(&out); return strdup("{\"error\":\"oom\"}"); }
    return out.data;
}

/* /proc/net/arp -> JSON array. */
char *procp_net_arp_json(void)
{
    char *buf = NULL;
    if (file_get_contents("/proc/net/arp", &buf) != 0 || !buf) {
        free(buf);
        return strdup("[]");
    }
    sbuf_t out;
    sbuf_init(&out);
    sbuf_append(&out, "[");
    char *save = NULL;
    for (char *line = strtok_r(buf, "\n", &save); line;
         line = strtok_r(NULL, "\n", &save)) {
        if (strncmp(line, "IP address", 10) == 0) continue;
        char ip[64] = {0}, hw[32] = {0}, flags[16] = {0}, dev[32] = {0};
        if (sscanf(line, "%63s %*s %31s %15s %*s %31s", ip, hw, flags, dev) < 4) continue;
        if (out.len > 1) sbuf_append(&out, ",");
        sbuf_appendf(&out,
            "{\"ip\":\"%s\",\"mac\":\"%s\",\"flags\":\"%s\",\"device\":\"%s\"}",
            ip, hw, flags, dev);
    }
    sbuf_append(&out, "]");
    free(buf);
    if (out.oom) { sbuf_free(&out); return strdup("[]"); }
    return out.data;
}

/* /proc/mounts -> JSON array. */
char *procp_mounts_json(void)
{
    char *buf = NULL;
    if (file_get_contents("/proc/mounts", &buf) != 0 || !buf) {
        free(buf);
        return strdup("[]");
    }
    sbuf_t out;
    sbuf_init(&out);
    sbuf_append(&out, "[");
    char *save = NULL;
    for (char *line = strtok_r(buf, "\n", &save); line;
         line = strtok_r(NULL, "\n", &save)) {
        char dev[128] = {0}, mnt[256] = {0}, type[32] = {0}, opts[256] = {0};
        if (sscanf(line, "%127s %255s %31s %255s", dev, mnt, type, opts) < 4) continue;
        if (out.len > 1) sbuf_append(&out, ",");
        sbuf_append(&out, "{\"dev\":");
        sbuf_json_str(&out, dev);
        sbuf_append(&out, ",\"mnt\":");
        sbuf_json_str(&out, mnt);
        sbuf_append(&out, ",\"type\":");
        sbuf_json_str(&out, type);
        sbuf_append(&out, ",\"opts\":");
        sbuf_json_str(&out, opts);
        sbuf_append(&out, "}");
    }
    sbuf_append(&out, "]");
    free(buf);
    if (out.oom) { sbuf_free(&out); return strdup("[]"); }
    return out.data;
}

/* /sys/class/net walk -> JSON array of interfaces with MAC, operstate,
 * type and (where exposed) speed/duplex from one-line attribute files. */
char *procp_interfaces_json(void)
{
    const char *netdir = "/sys/class/net";
    DIR *d = opendir(netdir);
    if (!d) return strdup("[]");
    sbuf_t out;
    sbuf_init(&out);
    sbuf_append(&out, "[");
    struct dirent *e;
    while ((e = readdir(d)) != NULL) {
        if (e->d_name[0] == '.') continue;
        char path[512], mac[128] = {0}, state[64] = {0}, speed[32] = {0}, duplex[32] = {0};

        snprintf(path, sizeof path, "%s/%s/address", netdir, e->d_name);
        read_line(path, mac, sizeof mac);

        snprintf(path, sizeof path, "%s/%s/operstate", netdir, e->d_name);
        read_line(path, state, sizeof state);

        /* speed/duplex only exist for some devices; missing file -> empty. */
        snprintf(path, sizeof path, "%s/%s/speed", netdir, e->d_name);
        read_line(path, speed, sizeof speed);
        snprintf(path, sizeof path, "%s/%s/duplex", netdir, e->d_name);
        read_line(path, duplex, sizeof duplex);

        if (out.len > 1) sbuf_append(&out, ",");
        sbuf_appendf(&out, "{\"name\":\"%s\",\"mac\":\"%s\",\"state\":\"%s\","
                            "\"speed\":\"%s\",\"duplex\":\"%s\"}",
                    e->d_name, mac, state, speed, duplex);
    }
    closedir(d);
    sbuf_append(&out, "]");
    if (out.oom) { sbuf_free(&out); return strdup("[]"); }
    return out.data;
}
