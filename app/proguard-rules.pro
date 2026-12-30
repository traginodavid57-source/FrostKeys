# Keep native methods
-keepclassmembers class * {
    native <methods>;
}

# JNI symbols are resolved by name from libbergamot_bridge.so
-keep class helium314.keyboard.latin.translation.BergamotBridge { *; }

# Keep classes that are used as a parameter type of methods that are also marked as keep
# to preserve changing those methods' signature.
-keep class helium314.keyboard.latin.dictionary.Dictionary
-keep class helium314.keyboard.latin.NgramContext
-keep class helium314.keyboard.latin.makedict.ProbabilityInfo

# after upgrading to gradle 8, stack traces contain "unknown source"
-keepattributes SourceFile,LineNumberTable
-dontobfuscate

# ONNX Runtime JNI accesses Java members by name.
-keep class ai.onnxruntime.** { *; }
-keep class helium314.keyboard.latin.translation.BergamotBridge { *; }

-keep class helium314.keyboard.latin.voice.VoiceNative { *; }
