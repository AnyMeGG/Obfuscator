/*
 * jni_bridge — JNI entry points for librootkit.so.
 *
 * String in / JSON string out; the Kotlin layer owns JSON interpretation,
 * the C layer owns syscall-level work. C strings returned by the tools are
 * malloc'd by the C layer and handed to Java via NewStringUTF, then freed
 * on this side (the JVM copies during conversion).
 */
#define _GNU_SOURCE
#include "common.h"

#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* Implemented in rootscan.c */
char *rootscan_tcp(const char *host, int lo, int hi, int n_ports_only);
/* Implemented in procparse.c */
char *procp_net_tcp_json(void);
char *procp_net_arp_json(void);
char *procp_mounts_json(void);
char *procp_interfaces_json(void);

static jstring to_jstring(JNIEnv *env, char *cstr)
{
    jstring js = (*env)->NewStringUTF(env, cstr);
    free(cstr); /* JVM already copied the bytes */
    return js;
}

JNIEXPORT jstring JNICALL
Java_com_rootscope_toolkit_core_Native_tcpScan(JNIEnv *env, jobject thiz,
                                                jstring jhost, jint port_lo,
                                                jint port_hi, jint n_ports_only)
{
    (void)thiz;
    const char *host = (*env)->GetStringUTFChars(env, jhost, NULL);
    if (!host) return (*env)->NewStringUTF(env, "{\"error\":\"host oom\"}");
    char *res = rootscan_tcp(host, (int)port_lo, (int)port_hi, n_ports_only ? 1 : 0);
    (*env)->ReleaseStringUTFChars(env, jhost, host);
    if (!res) return (*env)->NewStringUTF(env, "{\"error\":\"oom\"}");
    return to_jstring(env, res);
}

JNIEXPORT jstring JNICALL
Java_com_rootscope_toolkit_core_Native_procNetTcp(JNIEnv *env, jobject thiz)
{
    (void)thiz;
    return to_jstring(env, procp_net_tcp_json());
}

JNIEXPORT jstring JNICALL
Java_com_rootscope_toolkit_core_Native_procNetArp(JNIEnv *env, jobject thiz)
{
    (void)thiz;
    return to_jstring(env, procp_net_arp_json());
}

JNIEXPORT jstring JNICALL
Java_com_rootscope_toolkit_core_Native_procMounts(JNIEnv *env, jobject thiz)
{
    (void)thiz;
    return to_jstring(env, procp_mounts_json());
}

JNIEXPORT jstring JNICALL
Java_com_rootscope_toolkit_core_Native_sysInterfaces(JNIEnv *env, jobject thiz)
{
    (void)thiz;
    return to_jstring(env, procp_interfaces_json());
}
