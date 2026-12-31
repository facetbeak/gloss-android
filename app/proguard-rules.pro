# Modified for Gloss: retain native Vosk and JNA bindings.
-keep class com.sun.jna.* { *; }
-keepclassmembers class * extends com.sun.jna.* { public *; }
-dontwarn java.awt.**
-keep class org.vosk.LibVosk { *; }
