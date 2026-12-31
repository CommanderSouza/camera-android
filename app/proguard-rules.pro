# Nothing is created by its name, apart from what the manifest names and what these libraries call from C++ and Rust.
-keep class local.camera.translate.Native { *; }
-keep class org.opencv.core.** { *; }
-keepclasseswithmembernames class org.opencv.** { native <methods>; }
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
