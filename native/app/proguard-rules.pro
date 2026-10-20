# Spotify App Remote SDK (Gson で型をリフレクション解決する)
-keep class com.spotify.protocol.** { *; }
-keep class com.spotify.android.appremote.** { *; }
-dontwarn com.spotify.base.annotations.NotNull

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class com.beatwalk.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
