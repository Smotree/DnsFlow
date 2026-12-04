-keep class ru.dnsflow.app.data.** { *; }

# Crash reports (GitHub issues) must name real classes, files and lines: shrink, but don't rename.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
