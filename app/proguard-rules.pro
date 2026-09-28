# Hermes Companion has no reflection-heavy dependencies.

# sherpa-onnx native code reads its config classes by field name over JNI.
-keep class com.k2fsa.sherpa.onnx.** { *; }
