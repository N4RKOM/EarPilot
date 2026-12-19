# Hilt, Compose and AndroidX publish consumer keep rules. Keep only application entry points
# referenced by the Android framework and model enum names persisted in preferences.
-keep class com.n4r.earpilot.MainActivity { *; }
-keep class com.n4r.earpilot.RlmeApplication { *; }
-keepclassmembers enum com.n4r.earpilot.protocol.** { *; }
