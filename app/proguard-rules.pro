# Keep Media3 / ExoPlayer classes intact for reflection
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Keep DoramaTV entry points and data models clean
-keep class com.doramatv.app.DoramaApp { *; }
-keep class com.doramatv.app.ui.MainActivity { *; }
-keep class com.doramatv.app.ui.PlayerActivity { *; }
-keep class com.doramatv.app.data.** { *; }
-keep class com.doramatv.app.util.** { *; }

# Keep org.json & Android crypto APIs
-keep class org.json.** { *; }
-dontwarn org.json.**
