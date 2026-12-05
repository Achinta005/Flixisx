-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# NewPipe's player JavaScript runtime uses reflection.
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn java.beans.**
-dontwarn jdk.dynalink.**
-dontwarn org.mozilla.javascript.tools.**
