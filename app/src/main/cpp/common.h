/*
 * RootScope native core — shared definitions.
 *
 * Two artifacts are built from this tree:
 *   librootkit.so — JNI library used in-app (TCP scanner, /proc parsers).
 *   librscap.so   — standalone root-side executable (AF_PACKET capture -> pcap)
 *                   packaged like a shared lib so AGP ships it in the APK's
 *                   native lib dir; executed via `su -c <libdir>/librscap.so ...`.
 */
#ifndef ROOTSCOPE_COMMON_H
#define ROOTSCOPE_COMMON_H

#include <stddef.h>
#include <stdint.h>

/* Classic pcap (not pcapng): sufficient for ETH_P_ALL captures, universally
 * readable by Wireshark / tcpdump / our PcapAnalyzer. */
#define PCAP_MAGIC      0xa1b2c3d4
#define PCAP_VERSION_MAJOR 2
#define PCAP_VERSION_MINOR 4
#define PCAP_SNAPLEN    0xffff
#define PCAP_LINKTYPE_EN10MB 1   /* DLT_EN10MB: matches AF_PACKET SOCK_RAW frames */

#pragma pack(push, 1)
typedef struct {
    uint32_t magic;
    uint16_t version_major, version_minor;
    int32_t  thiszone;   /* 0: UTC timestamps */
    uint32_t sigfigs;    /* 0 */
    uint32_t snaplen;
    uint32_t linktype;
} pcap_g_hdr_t;

typedef struct {
    uint32_t ts_sec;
    uint32_t ts_usec;
    uint32_t incl_len;
    uint32_t orig_len;
} pcap_r_hdr_t;
#pragma pack(pop)

/* Growable text buffer used to assemble JSON in C without pulling a JSON
 * dependency into the NDK build. */
typedef struct {
    char  *data;
    size_t len, cap;
    int    oom;
} sbuf_t;

void   sbuf_init(sbuf_t *b);
void   sbuf_free(sbuf_t *b);
void   sbuf_append(sbuf_t *b, const char *s);
void   sbuf_appendf(sbuf_t *b, const char *fmt, ...)
    __attribute__((format(printf, 2, 3)));
/* Append s as a JSON string literal (quotes + escapes). */
void   sbuf_json_str(sbuf_t *b, const char *s);

#endif /* ROOTSCOPE_COMMON_H */
