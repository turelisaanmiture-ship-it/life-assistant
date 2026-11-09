# Keep serializers through their generated rules; do not retain user data or API keys in logs.

# Native JNI reads model configuration fields and constructors by their original names.
-keep class com.k2fsa.sherpa.onnx.** { *; }
