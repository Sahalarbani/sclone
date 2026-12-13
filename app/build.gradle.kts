plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing release Sclone: kredensial HANYA dari environment (CI
// mengisinya dari GitHub Actions secrets SCLONE_*; keystore di-decode
// workflow ke file temp runner). Tanpa env ini (build lokal/debug)
// signingConfig release tidak dibuat dan konfigurasi tidak crash —
// build release tanpa secret akan unsigned, bukan gagal konfigurasi.
val scloneKeystorePath = System.getenv("SCLONE_KEYSTORE_PATH")
val scloneKeystorePassword = System.getenv("SCLONE_KEYSTORE_PASSWORD")
val scloneKeyAlias = System.getenv("SCLONE_KEY_ALIAS")
val scloneKeyPassword = System.getenv("SCLONE_KEY_PASSWORD")
val hasReleaseSigning = !scloneKeystorePath.isNullOrBlank() &&
    !scloneKeystorePassword.isNullOrBlank() &&
    !scloneKeyAlias.isNullOrBlank() &&
    !scloneKeyPassword.isNullOrBlank()

android {
    namespace = "com.arbdevai.webclone"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.arbdevai.webclone"
        minSdk = 28
        targetSdk = 34
        versionCode = 4
        versionName = "0.3.0"
    }

    // Dua engine untuk dibandingkan, UI + daftar layanan + slot sama:
    // - webview: Sclone utama (Chromium WebView, proses per slot).
    //   DIBEKUKAN di 0.3.0 / versionCode 4, tidak dibangun CI lagi.
    // - gecko:   Sclone Gecko (GeckoView/Firefox, contextId per slot),
    //            applicationIdSuffix ".gecko" supaya bisa terinstall
    //            berdampingan dengan varian WebView.
    //            Fokus pengembangan hanya Gecko; distribusi lewat
    //            GitHub Releases Sahalarbani/sclone, tag v<versi>-gecko,
    //            asset Sclone-Gecko-v<versi>.apk (in-app update).
    flavorDimensions += "engine"
    productFlavors {
        create("webview") {
            dimension = "engine"
        }
        create("gecko") {
            dimension = "engine"
            applicationIdSuffix = ".gecko"
            // 0.5.0-gecko: in-app update dari GitHub Releases +
            // release signed keystore tetap + R8/shrinkResources +
            // native lib tanpa ekstrak (installed lebih kecil).
            versionCode = 7
            versionName = "0.5.0"
            versionNameSuffix = "-gecko"
            // GeckoView arm64 saja supaya APK tidak meledak oleh ABI lain.
            // Konsekuensi: varian ini tidak jalan di HP 32-bit.
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(scloneKeystorePath!!)
                storePassword = scloneKeystorePassword
                keyAlias = scloneKeyAlias
                keyPassword = scloneKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // R8 + shrinkResources: classes.dex debug 10,3 MiB harus
            // menyusut. Keep rules GeckoView datang dari consumer
            // rules AAR Mozilla; keep tambahan kita di
            // proguard-rules.pro (nama class slot yang dibangun dari
            // string tidak boleh di-obfuscate).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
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
            // useLegacyPackaging=false: .so disimpan TIDAK terkompres
            // + page-aligned di APK dan extractNativeLibs=false,
            // jadi Android memuat libxul langsung dari APK tanpa
            // mengekstrak salinan 147 MiB ke penyimpanan.
            // Tradeoff terukur dari APK v0.4.0 (raw .so 146,9 MiB,
            // terkompres 65,0 MiB): unduhan naik 88 -> ~170 MiB,
            // tapi ukuran terinstall turun ~235 -> ~170 MiB
            // (belum data profil/cache). GeckoView mendukung
            // extractNativeLibs=false sejak m76; kita di 128.
            // Split/AAB tidak cocok untuk sideload GitHub Release.
            useLegacyPackaging = false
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
