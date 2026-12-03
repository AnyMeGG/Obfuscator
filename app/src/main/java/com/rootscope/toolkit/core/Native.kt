package com.rootscope.toolkit.core

/**
 * Native — JNI surface of librootkit.so.
 *
 * All functions return JSON strings produced by the C layer
 * (see app/src/main/cpp/jni_bridge.c):
 *   tcpScan      -> [{"port":N,"state":"open","banner":"..."}]
 *   procNetTcp   -> [{"af":"tcp","local":"IP:PORT","remote":"...","state":"0A",...}]
 *   procNetArp   -> [{"ip":"...","mac":"...","flags":"...","device":"..."}]
 *   procMounts   -> [{"dev":"...","mnt":"...","type":"...","opts":"..."}]
 *   sysInterfaces-> [{"name":"wlan0","mac":"...","state":"up","speed":"..."}]
 */
object Native {
    init {
        // Names in C: Java_com_rootscope_toolkit_core_Native_<method>.
        System.loadLibrary("rootkit")
    }

    /** Non-blocking connect() TCP scan of [portLo..portHi] on IPv4 [host]. */
    external fun tcpScan(host: String, portLo: Int, portHi: Int, portsOnly: Boolean): String

    /** /proc/net/tcp + tcp6 socket tables as JSON. */
    external fun procNetTcp(): String

    /** /proc/net/arp neighbor cache as JSON. */
    external fun procNetArp(): String

    /** /proc/mounts as JSON. */
    external fun procMounts(): String

    /** /sys/class/net interface inventory as JSON. */
    external fun sysInterfaces(): String
}
