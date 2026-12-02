-keep class com.aptech.kinoremo.** { *; }
-keep class com.google.firebase.** { *; }
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**

# Keep Accessibility Service
-keep class * extends android.accessibilityservice.AccessibilityService { *; }

# Keep MediaProjection related
-keep class android.media.** { *; }
