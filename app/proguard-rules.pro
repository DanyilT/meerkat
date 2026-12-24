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

# SSH. JSch creates these classes by name, from its table of algorithms, so R8 cannot see that they are used. It does
# not complain when one is missing, but quietly does without that kind of encryption. These are the ones that
# JschLibrary asks for, and those for reading key files. After a change here or a new version of JSch, connect a
# release build to a current OpenSSH server: the connection's details must say "mlkem768x25519-sha256".
#
# JSch also checks that such a class implements the right interface. R8 would drop the ones it finds no other use for.
-keep interface com.jcraft.jsch.*
-keep class com.jcraft.jsch.DH* { <init>(); }
-keep class com.jcraft.jsch.jce.* { <init>(); }
-keep class com.jcraft.jsch.bc.Argon2 { <init>(); }
-keep class com.jcraft.jsch.bc.ChaCha20Poly1305 { <init>(); }
-keep class com.jcraft.jsch.bc.KeyPairGenEdDSA { <init>(); }
-keep class com.jcraft.jsch.bc.MLKEM768 { <init>(); }
-keep class com.jcraft.jsch.bc.SCrypt { <init>(); }
-keep class com.jcraft.jsch.bc.SNTRUP761 { <init>(); }
-keep class com.jcraft.jsch.bc.SignatureEd25519 { <init>(); }
-keep class com.jcraft.jsch.bc.XDH { <init>(); }
-keep class com.jcraft.jsch.CipherNone { <init>(); }
-keep class com.jcraft.jsch.UserAuthNone { <init>(); }
-keep class com.jcraft.jsch.UserAuthPassword { <init>(); }
-keep class com.jcraft.jsch.UserAuthKeyboardInteractive { <init>(); }
-keep class com.jcraft.jsch.UserAuthPublicKey { <init>(); }
-keep class com.jcraft.jsch.jbcrypt.JBCrypt { <init>(); }
# Parts of JSch for other systems, which this app does not use.
-dontwarn com.sun.jna.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.ietf.jgss.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.slf4j.**
-dontwarn javax.naming.**

# The rest of the app uses no reflection or serialization of its own, and its other
# libraries ship their own rules. Keep line numbers so release crash traces can still be read.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
