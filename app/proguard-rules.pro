# LiteRT-LM calls back into these classes from native code.
-keep class com.google.ai.edge.litertlm.** { *; }
# sherpa-onnx reads its settings objects by field name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
-dontwarn com.google.ai.edge.**
