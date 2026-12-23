# PERF-R8-1 (#1232): optimize and shrink, never rename. Crash reports, logs and
# class names written to stores stay readable without a mapping file.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# ONNX Runtime's native code looks up its Java classes, fields and constructors by name.
-keep class ai.onnxruntime.** { *; }

# R8 merges error types that look alike, so a crash report would name a generic
# exception instead of Atlas's own reason. Unused ones may still be removed.
-keep,allowshrinking class nl.atlas.gallery.** extends java.lang.Throwable
