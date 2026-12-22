import java.util.Properties

plugins {
    id("com.android.application") version "8.10.1"
    id("org.jetbrains.kotlin.android") version "2.1.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
    id("com.google.devtools.ksp") version "2.1.21-2.0.1"
}

val releaseAbis = listOf("arm64-v8a", "armeabi-v7a")
val splitApks = providers.gradleProperty("splitApks").orNull == "true"
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.sigmoid1723.bookreader"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.sigmoid1723.bookreader"
        minSdk = 24
        targetSdk = 36
        versionCode = 18
        versionName = "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }
    splits.abi {
        isEnable = splitApks
        if (splitApks) {
            reset()
            include(*releaseAbis.toTypedArray())
            isUniversalApk = true
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Keep both ARM ABIs for release and leave x86 available in debug for emulator tests.
            if (!splitApks) ndk { abiFilters += releaseAbis }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    androidResources {
        // Comics use the fixed-layout EPUB navigator, never Readium's DiViNa player.
        // Filter bundled dependency strings to English and drop unused Readium bundled fonts.
        localeFilters += listOf("en")
        ignoreAssetsPatterns += listOf(
            "divina",
            "AccessibleDfA*",
            "iAWriterDuospace*",
            "OpenDyslexic*",
            "LICENSE-IaWriterDuospace*",
            "LICENSE-AccessibleDfa*",
        )
    }
    packaging {
        resources {
            // Exclude unused BouncyCastle resources and Kotlin/Maven metadata.
            excludes += setOf(
                "org/bouncycastle/**",
                "DebugProbesKt.bin",
                "META-INF/README.md",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.version",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        // AGP disallows ndk.abiFilters with APK splits. Keep the universal APK ARM-only too.
        if (splitApks) variant.packaging.jniLibs.excludes.addAll("**/x86/**", "**/x86_64/**")
    }
    onVariants { variant ->
        // Shrink the standalone APK. Play's ABI splits can load native code directly from disk.
        variant.packaging.jniLibs.useLegacyPackaging.set(true)
        variant.packaging.jniLibs.useLegacyPackagingFromBundle.set(false)
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.fragment:fragment-ktx:1.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")
    val readiumVersion = "3.1.2"
    implementation("org.readium.kotlin-toolkit:readium-streamer:$readiumVersion")
    implementation("org.readium.kotlin-toolkit:readium-navigator:$readiumVersion")
    implementation("org.readium.kotlin-toolkit:readium-navigator-media-tts:$readiumVersion")
    implementation("androidx.media3:media3-session:1.7.1")
    implementation("org.readium.kotlin-toolkit:readium-adapter-pdfium-document:$readiumVersion")
    implementation("com.github.marain87:AndroidPdfViewer:3.2.8")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0") {
        exclude(group = "org.bouncycastle")
    }
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.k2fsa.sherpa.onnx:sherpa-onnx-static-link-onnxruntime:2.0.4@aar")
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.jsoup:jsoup:1.18.1")
    implementation("me.zhanghai.android.libarchive:library:1.1.6")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("org.apache.commons:commons-compress:1.27.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
