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

# NewPipe parses YouTube stream data with protobuf-lite messages that are read by field name (e.g. xtags_);
# shrinking/renaming those fields makes some videos fail with "Could not get audio streams".
-keep class org.schabi.newpipe.extractor.services.youtube.protos.** { *; }
-keep class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
