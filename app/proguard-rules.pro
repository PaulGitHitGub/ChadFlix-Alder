# NewPipeExtractor uses Rhino to evaluate player scripts.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
# NewPipe uses interpreted mode, without the JVM optimizer or JavaBeans conversion.
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**
# Keep RoomSeek source diagnostics readable in the minified TV build.
-keepnames,allowoptimization class androidx.media3.exoplayer.ExoPlaybackException
-keepnames,allowoptimization class androidx.media3.** extends java.io.IOException
# Audio language metadata uses protobuf-lite's reflective field lookup.
-keepclassmembers class org.schabi.newpipe.extractor.services.youtube.protos.** extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}
