# Keep Android VPN service / notification entry points
-keep class com.kranos.sshproxyvpn.MainActivity { *; }
-keep class com.kranos.sshproxyvpn.vpn.SshVpnService { *; }

# Keep LondonX tun2socks JNI wrapper.
# Native method names/classes can break if obfuscated.
-keep class com.LondonX.tun2socks.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Apache MINA SSHD / SSH client
# Safer for production because MINA uses providers, factories, and service loading.
-keep class org.apache.sshd.** { *; }
-keep class org.apache.mina.** { *; }
-dontwarn org.apache.sshd.**
-dontwarn org.apache.mina.**

# SLF4J logging facade
-keep class org.slf4j.** { *; }
-dontwarn org.slf4j.**

# Kotlin metadata / coroutines
-keep class kotlin.Metadata { *; }
-dontwarn kotlinx.coroutines.**

-keep class com.kranos.sshproxyvpn.auth.AccountStatusWorker { *; }

# org.json is platform API, usually no rule needed.