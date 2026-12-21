# BouncyCastle: keep the curve and digest classes looked up by name.
-keep class org.bouncycastle.crypto.** { *; }
-keep class org.bouncycastle.math.ec.custom.sec.** { *; }
-keep class org.bouncycastle.asn1.x9.** { *; }
-dontwarn org.bouncycastle.**

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# Nym core: JNI looks these methods up by their exact names.
-keep class app.dawny.wallet.core.net.NymNative { *; }
# The Nym core calls Android's certificate verifier (our copy, see CertificateVerifier.java) over JNI.
-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }

# Stack traces in Play Console stay readable after shrinking.
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

# CameraX and WebKit ship their own rules; ZXing only needs its decoders kept.
-keep class com.google.zxing.qrcode.** { *; }
