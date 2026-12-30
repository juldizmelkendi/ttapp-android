# Keep JNI entrypoints for ShazamNative
-keep class com.personal.tiktokmp3bot.ShazamNative {
    *;
}
# Suppress harmless OkHttp/Okio optional warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
