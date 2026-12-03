# Keep JNI entry points — they are located by name from native code.
-keepclasseswithmembernames class com.rootscope.toolkit.core.Native {
    native <methods>;
}
-keep class com.rootscope.toolkit.core.Native { *; }

# kotlinx-coroutines
-dontwarn kotlinx.coroutines.**
