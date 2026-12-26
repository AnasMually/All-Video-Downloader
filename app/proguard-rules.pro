-keep class com.yausername.** { *; }
-dontwarn com.yausername.**

# Keep readable stack traces for Firebase Crashlytics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
