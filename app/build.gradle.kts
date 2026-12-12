plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.arbdevai.webclone"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.arbdevai.webclone"
        minSdk = 28
        targetSdk = 34
        versionCode = 2
        versionName = "0.2.0"
    }

    // Dua engine untuk dibandingkan, UI + daftar layanan + slot sama:
    // - webview: Sclone utama (Chromium WebView, proses per slot).
    // - gecko:   Sclone Gecko (GeckoView/Firefox, contextId per slot),
    //            applicationIdSuffix ".gecko" supaya bisa terinstall
    //            berdampingan dengan varian WebView.
    flavorDimensions += "engine"
    productFlavors {
        create("webview") {
            dimension = "engine"
        }
        create("gecko") {
            dimension = "engine"
            applicationIdSuffix = ".gecko"
            // 0.2.1-gecko: fix profil tidak bisa dibuka (nama class slot
            // dibangun dari packageName flavor). Flavor webview tetap
            // 0.2.0 / versionCode 2, perilakunya tidak diubah.
            versionCode = 3
            versionName = "0.2.1"
            versionNameSuffix = "-gecko"
            // GeckoView arm64 saja supaya APK tidak meledak oleh ABI lain.
            // Konsekuensi: varian ini tidak jalan di HP 32-bit.
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            // GeckoView memuat library native-nya sendiri dari APK.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // Flavor webview sengaja tanpa dependency: framework Android saja.
    // GeckoView 128 (Juli 2024) dipilih karena kompatibel dengan
    // compileSdk 34 + AGP 8.5.2 + Kotlin 2.0.21 proyek ini; versi yang
    // jauh lebih baru menuntut compileSdk lebih tinggi. Artifact
    // arm64-v8a saja (bukan universal) untuk menahan ukuran.
    "geckoImplementation"(
        "org.mozilla.geckoview:geckoview-arm64-v8a:128.0.20240704121409"
    )
}
