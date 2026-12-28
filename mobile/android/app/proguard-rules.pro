# The default Android rules preserve methods declared native. These libraries
# also look up JVM classes, fields, constructors and callbacks by name from C++
# and don't ship consumer rules for those lookups.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class com.google.ai.edge.litertlm.** { *; }
