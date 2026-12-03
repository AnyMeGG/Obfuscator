# RootScope

A native Android penetration-testing toolkit for **authorized security
engagements only**. It uses root privileges to give the operator real,
low-overhead, system-level tooling — no simulated features:

| Area | What it actually does |
| --- | --- |
| Port scanning | Native C non-blocking connect() scan (poll-based, up to 4096 concurrent sockets) with banner grabbing — `cpp/rootscan.c` |
| Packet capture | Native C `AF_PACKET` `SOCK_RAW` capture executable writing classic pcap, with a BPF-style filter engine (`tcp/udp/icmp/arp/host/port/not`) — `cpp/rscap.c` |
| System inventory | Direct `/proc/net/{tcp,tcp6,arp}`, `/proc/mounts`, `/sys/class/net` readers in C — `cpp/procparse.c` |
| Root operations | `su -c` process execution with streamed I/O and process-group kill — `core/RootShell.kt` |
| Wireless survey | Framework Wi-Fi scan (RSSI/channel/security) + root `iw`/`wpa_cli` association details — `modules/WifiSurvey.kt` |
| Host discovery | Root `ping` sweep (bounded concurrency) + native ARP-cache readback — `modules/NetRecon.kt` |
| Capture analysis | Pure-Kotlin classic-pcap parser with conversation/protocol statistics — `modules/PcapAnalyzer.kt` |
| Root console | Real streaming root shell with history — `modules/Console.kt` |

## Build

Requires: Android SDK (API 34), NDK `26.3.11579264` (or edit
`app/build.gradle.kts` `ndkVersion`), CMake ≥ 3.22, JDK 17+.

```bash
# point the build at your SDK (or set ANDROID_HOME)
echo "sdk.dir=/path/to/android-sdk" > local.properties

# build the APK (debug for on-device testing)
./gradlew :app:assembleDebug
# release (signed with your key via gradle signingConfig)
./gradlew :app:assembleRelease
```

The native layer builds two artifacts:
- `librootkit.so` — JNI library for in-process scanning/parsing.
- `librscap.so` — a standalone **executable** packaged with a `.so` name
  so the Gradle plugin ships it inside the APK; at first run the app copies
  it to its files dir and `chmod 755`s it via root.

## Requirements on device

- Android 10+ (API 29), arm64/armv7/x86_64.
- A rooted device with a working `su` (Magisk, KernelSU or similar).
- Location permission for Wi-Fi scan results (Android requirement).
- The test device/network must be part of your authorized engagement scope.

## Architecture

```
app/src/main/cpp/          Native C (scanner, capture tool, /proc parsers, JNI bridge)
app/src/main/java/.../core  RootShell (su), Rscap driver, CaptureService, Report
app/src/main/java/.../modules DeviceAudit, NetRecon, PcapAnalyzer, WifiSurvey, Console
app/src/main/java/.../ui   Compose UI: authorization gate + 5 tabs
app/src/test/              JVM unit tests (pcap parser)
```

Data flow: C tools emit JSON → Kotlin modules parse with org.json → Compose
screens render; root-requiring work happens in the `rscap` child process
or via `su -c`, so the app itself never needs to run elevated.

## Design choices (why it's fast)

- **One syscall loop, zero GC**: the scanner and capture run in tight C
  loops with fixed buffers; no per-packet allocations.
- **poll(2) instead of thread pools**: 4096 concurrent connects serviced
  from one thread.
- **Streamed I/O everywhere**: console/capture output reaches the UI as
  lines arrive.
- **Classic pcap output**: directly loadable in Wireshark/tcpdump, and
  parseable by our analyzer without native libpcap.

## Continuous integration

`.github/workflows/ci.yml` runs on every push/PR to `main`:

1. **JVM unit tests** — `:app:testDebugUnitTest` (pcap parser and other
   Android-free logic).
2. **Native compile check** — strict `gcc -Wall -Wextra` pass over every
   C file plus functional smoke tests on the host: the port scanner must
   detect a live listener, the `/proc` parsers must read real kernel
   tables, and `rscap` must exit with the correct root-required failure
   code when unprivileged.
3. **Debug APK** — full AGP + CMake/NDK build; the APK and native build
   metadata are uploaded as workflow artifacts.

## Authorization / legal

RootScope is built for penetration testing systems and networks you own or
have explicit written permission to test. The app gates all functionality
behind an authorization acknowledgement on first launch. Unauthorized use
against third-party networks or devices is prohibited and may be illegal
(computer misuse laws vary by jurisdiction). Operators are responsible for
compliance with all applicable laws, regulations and engagement terms.
