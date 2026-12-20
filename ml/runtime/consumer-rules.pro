# ONNX Runtime's JNI layer creates and reads these Java classes by name (OnnxTensor, OrtSession results, ...).
-keep class ai.onnxruntime.** { *; }
