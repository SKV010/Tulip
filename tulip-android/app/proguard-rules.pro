# Tulip ProGuard / R8 Keep Rules

# Keep DataStore & Preferences
-keep class androidx.datastore.** { *; }
-dontwarn androidx.datastore.**

# Keep CameraX & Camera2 internals
-keep class androidx.camera.** { *; }

# Keep AGSL RuntimeShader / graphics effects
-keep class android.graphics.RuntimeShader { *; }
-keep class android.graphics.RenderEffect { *; }

# Keep model & serialization classes
-keep class com.tulip.app.data.model.** { *; }
