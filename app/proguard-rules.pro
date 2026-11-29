# Release shrinking is currently OFF (isMinifyEnabled = false in app/build.gradle.kts), so these rules are
# not used yet. They are here for when shrinking is turned on. Test every screen and the USB card reader
# on a release build before shipping a shrunk build.

# Firebase Realtime Database reads and writes data classes by name
-keepattributes Signature
-keepattributes *Annotation*
-keepclassmembers class com.example.rfidpaymentsys.data.** { *; }

# USB serial library used for the RFID reader
-keep class com.hoho.android.usbserial.** { *; }

# Keep readable stack traces
-keepattributes SourceFile,LineNumberTable
