# Keep annotations and WebView JS bridges (used by Readium navigator and Compose)
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep native JNI bindings and data classes accessed from native PDFium / AndroidPdfViewer code
-keep class com.shockwave.pdfium.** { *; }
-keep class com.github.barteksc.pdfviewer.** { *; }
-keep class org.readium.adapter.pdfium.** { *; }

# Keep Readium publication/navigator reflection, Parcelables, and JS bridge classes
-keep class org.readium.r2.navigator.** { *; }
-keep class org.readium.r2.shared.publication.** { *; }
-keep class com.sigmoid1723.bookreader.EditorialHighlightStyle { *; }

# Keep PDFBox / BouncyCastle classes referenced reflectively
-keep class org.bouncycastle.jce.provider.BouncyCastleProvider { *; }
-keep class org.bouncycastle.jcajce.provider.symmetric.AES$* { *; }
-keep class org.bouncycastle.jcajce.provider.digest.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
-dontwarn org.apache.commons.compress.**
-dontwarn org.bouncycastle.**
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn org.readium.**
-dontwarn javax.imageio.**
-dontwarn java.awt.**
