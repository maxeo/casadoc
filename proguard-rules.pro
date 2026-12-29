# il codice è pubblico: coi nomi veri le tracce del registro si leggono anche nella versione pubblicata
-dontobfuscate
-keepattributes LineNumberTable

# pdfbox-android: le foto JPEG 2000 vogliono una libreria in più che qui non serve
-dontwarn com.gemalto.jp2.**

# estende classi che Android costruisce solo dal loro pacchetto: non deve cambiarne
-keep class android.print.PdfExport** { *; }

# i metodi che la pagina del visore chiama dalla WebView
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# JSch (SFTP) cerca per nome le classi degli algoritmi: si tengono quelle elencate in cloud/sftp/SftpLinks.kt, e quelle delle chiavi con
# la frase. Le altre (Twofish, Argon2, post-quantistici…) R8 le toglie
-keep class com.jcraft.jsch.jce.Random,com.jcraft.jsch.jce.MD5,com.jcraft.jsch.jce.SHA1,com.jcraft.jsch.jce.SHA256,com.jcraft.jsch.jce.SHA384,com.jcraft.jsch.jce.SHA512 { <init>(); }
-keep class com.jcraft.jsch.jce.AES*,com.jcraft.jsch.jce.TripleDESCBC,com.jcraft.jsch.jce.HMACSHA1,com.jcraft.jsch.jce.HMACSHA256,com.jcraft.jsch.jce.HMACSHA512,com.jcraft.jsch.jce.HMACSHA256ETM,com.jcraft.jsch.jce.HMACSHA512ETM { <init>(); }
-keep class com.jcraft.jsch.jce.DH,com.jcraft.jsch.jce.ECDHN,com.jcraft.jsch.jce.PBKDF2*,com.jcraft.jsch.jce.KeyPairGenRSA,com.jcraft.jsch.jce.KeyPairGenECDSA,com.jcraft.jsch.jce.SignatureRSASHA256,com.jcraft.jsch.jce.SignatureRSASHA512,com.jcraft.jsch.jce.SignatureECDSA* { <init>(); }
-keep class com.jcraft.jsch.bc.XDH,com.jcraft.jsch.bc.SignatureEd25519,com.jcraft.jsch.bc.KeyPairGenEdDSA,com.jcraft.jsch.jbcrypt.JBCrypt,com.jcraft.jsch.CipherNone { <init>(); }
-keep class com.jcraft.jsch.DH25519,com.jcraft.jsch.DHEC256,com.jcraft.jsch.DHEC384,com.jcraft.jsch.DHEC521,com.jcraft.jsch.DHGEX256,com.jcraft.jsch.DHG16,com.jcraft.jsch.DHG14256 { <init>(); }
-keep class com.jcraft.jsch.UserAuthNone,com.jcraft.jsch.UserAuthPassword,com.jcraft.jsch.UserAuthKeyboardInteractive,com.jcraft.jsch.UserAuthPublicKey { <init>(); }
-dontwarn com.sun.jna.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.ietf.jgss.**

# smbj (SMB) avvisa le sue parti con mbassador, che trova i metodi @Handler per riflessione
-keep class net.engio.mbassy.** { *; }
-keepclassmembers class com.hierynomus.** { @net.engio.mbassy.listener.Handler <methods>; }
-keepattributes RuntimeVisibleAnnotations
-dontwarn javax.el.**
-dontwarn org.slf4j.impl.**

# OkHttp: servizi crittografici facoltativi che qui non ci sono
-dontwarn org.bouncycastle.jsse.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# LiteRT: il codice nativo cerca queste classi per nome, e le costruisce. Lo scaricamento dei modelli dal Play Store non è nell'app
-keep class com.google.ai.edge.litert.LiteRtException,com.google.ai.edge.litert.TensorBufferRequirements,com.google.ai.edge.litert.TensorType,com.google.ai.edge.litert.TensorType$* { *; }
-dontwarn com.google.ai.edge.litert.deployment.**
