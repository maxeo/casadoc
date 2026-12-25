# pdfbox-android: le foto JPEG 2000 vogliono una libreria in più che qui non serve
-dontwarn com.gemalto.jp2.**

# estende classi che Android costruisce solo dal loro pacchetto: non deve cambiarne
-keep class android.print.PdfExport** { *; }

# i metodi che la pagina del visore chiama dalla WebView
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
