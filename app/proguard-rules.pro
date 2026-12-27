-keep class com.yausername.** { *; }
-dontwarn com.yausername.**

# Keep readable stack traces for Firebase Crashlytics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Unused desktop wrappers inside pure-Java Jump3r MP3 encoder
-dontwarn javax.sound.**
-dontwarn java.beans.**
