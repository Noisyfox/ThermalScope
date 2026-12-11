# ThermalScope Release ProGuard / R8 Rules
-keep class com.thermalscope.app.protocol.** { *; }
-keep class com.thermalscope.app.thermal.** { *; }
-dontwarn kotlinx.coroutines.**
