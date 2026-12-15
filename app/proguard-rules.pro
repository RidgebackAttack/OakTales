# Eigener App-Code bleibt vollständig erhalten (Serialisierung, WorkManager, Media-Dienst) –
# R8 verkleinert vor allem die großen Bibliotheken (Compose, Icons, Media3).
-keep class io.github.ridgebackattack.oaktales.** { *; }

# Lesbare Stacktraces
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile
