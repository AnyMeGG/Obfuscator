# RootScope native layer.
#
# Two targets:
#   rootkit      — JNI library used in-process (scanner + /proc parsers).
#   rscap        — standalone root-side executable, installed with the
#                  same library packaging trick as `librscap.so` so AGP
#                  bundles it into the APK's native lib dir; the app chmods
#                  it executable at runtime and runs it via su.
cmake_minimum_required(VERSION 3.22.1)
project(rootscope C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_BUILD_TYPE Release)

add_compile_options(-O2 -fvisibility=hidden -Wall -Wextra)
add_definitions(-D_GNU_SOURCE)

# ---- JNI library (in-process, unprivileged side of the split) ----
add_library(rootkit SHARED
    jni_bridge.c
    rootscan.c
    procparse.c
    sbuf.c
)
target_link_libraries(rootkit log)

# ---- rscap: root-side capture executable ----
add_executable(rscap
    rscap.c
    sbuf.c
)
target_link_libraries(rscap log)
# Build as `librscap.so` in the APK's jniLibs directory; executed at
# runtime via su (AGP only packages .so files into the APK, not bare
# executables).
set_target_properties(rscap PROPERTIES
    OUTPUT_NAME "rscap"
    PREFIX "lib"
    SUFFIX ".so"
)
