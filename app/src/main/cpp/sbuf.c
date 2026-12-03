/* sbuf + JSON helpers (see common.h). */
#define _GNU_SOURCE
#include "common.h"

#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

void sbuf_init(sbuf_t *b) {
    b->cap = 4096;
    b->data = (char *)malloc(b->cap);
    if (!b->data) { b->cap = 0; b->oom = 1; return; }
    b->data[0] = '\0';
    b->len = 0;
    b->oom = 0;
}

void sbuf_free(sbuf_t *b) {
    free(b->data);
    b->data = NULL; b->len = b->cap = 0;
}

static void sbuf_reserve(sbuf_t *b, size_t need) {
    if (b->oom) return;
    if (b->len + need + 1 <= b->cap) return;
    size_t ncap = b->cap ? b->cap : 4096;
    while (ncap < b->len + need + 1) ncap *= 2;
    char *nd = (char *)realloc(b->data, ncap);
    if (!nd) { b->oom = 1; return; }
    b->data = nd;
    b->cap = ncap;
}

void sbuf_append(sbuf_t *b, const char *s) {
    if (!s) s = "";
    size_t n = strlen(s);
    sbuf_reserve(b, n);
    if (b->oom) return;
    memcpy(b->data + b->len, s, n);
    b->len += n;
    b->data[b->len] = '\0';
}

void sbuf_appendf(sbuf_t *b, const char *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    va_list ap2;
    va_copy(ap2, ap);
    int n = vsnprintf(NULL, 0, fmt, ap);
    va_end(ap);
    if (n < 0) { va_end(ap2); return; }
    sbuf_reserve(b, (size_t)n);
    if (b->oom) { va_end(ap2); return; }
    vsnprintf(b->data + b->len, (size_t)n + 1, fmt, ap2);
    va_end(ap2);
    b->len += (size_t)n;
}

void sbuf_json_str(sbuf_t *b, const char *s) {
    if (!s) s = "";
    sbuf_append(b, "\"");
    for (const unsigned char *p = (const unsigned char *)s; *p; p++) {
        switch (*p) {
        case '"':  sbuf_append(b, "\\\""); break;
        case '\\': sbuf_append(b, "\\\\"); break;
        case '\b': sbuf_append(b, "\\b");  break;
        case '\f': sbuf_append(b, "\\f");  break;
        case '\n': sbuf_append(b, "\\n");  break;
        case '\r': sbuf_append(b, "\\r");  break;
        case '\t': sbuf_append(b, "\\t");  break;
        default:
            if (*p < 0x20 || *p == 0x7f) {
                char tmp[8];
                snprintf(tmp, sizeof tmp, "\\u%04x", *p);
                sbuf_append(b, tmp);
            } else {
                char tmp[2] = { (char)*p, 0 };
                sbuf_append(b, tmp);
            }
        }
    }
    sbuf_append(b, "\"");
}
