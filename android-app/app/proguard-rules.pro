# Keep UniFFI / JNI native bridge classes
-keep class com.ferrofiles.app.core.** { *; }
-keep class com.ferrofiles.app.bridge.** { *; }
-keep class com.ferrofiles.app.service.** { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Keep JSch SFTP implementation classes and silence optional dependency warnings
-keep class com.jcraft.jsch.** { *; }
-dontwarn org.ietf.jgss.**
-dontwarn com.sun.jna.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.bouncycastle.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.slf4j.**
