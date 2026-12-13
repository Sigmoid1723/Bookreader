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
-keep class org.readium.r2.navigator.epub.** { *; }
-keep class org.readium.r2.navigator.html.** { *; }
-keep class org.readium.r2.navigator.pager.** { *; }
-keep class org.readium.r2.navigator.preferences.** { *; }
-keep class org.readium.r2.navigator.R2* { *; }
-keep class org.readium.r2.navigator.Decoration** { *; }
-keep class org.readium.r2.shared.publication.** { *; }
-keep class com.sigmoid1723.bookreader.EditorialHighlightStyle { *; }

# Keep PDFBox standard password security handler instantiated reflectively by SecurityHandlerFactory
-keep class com.tom_roush.pdfbox.pdmodel.encryption.StandardSecurityHandler { <init>(...); }

# Keep only the Sherpa-ONNX TTS classes accessed via JNI
-keep class com.k2fsa.sherpa.onnx.OfflineTts** { *; }
-keep class com.k2fsa.sherpa.onnx.GeneratedAudio { *; }
-keep class com.k2fsa.sherpa.onnx.GenerationConfig { *; }

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

-dontwarn com.k2fsa.sherpa.onnx.**
-dontwarn org.bouncycastle.**
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn org.readium.**
-dontwarn javax.imageio.**
-dontwarn java.awt.**
