# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# JNI bridge: the Rust .so exports symbols named
# Java_com_englesoft_netspeedindicator_core_util_RustBridge_*. R8 must not
# rename this class or its native methods, or JNI lookup fails at runtime.
-keep class com.englesoft.netspeedindicator.core.util.RustBridge { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}