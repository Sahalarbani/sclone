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
            // 0.5.4-gecko: perbaikan prioritas audit v0.5.3 —
            // backup sesi dimatikan (allowBackup=false + aturan
            // ekstraksi), hapus data slot ditunggu + slot dikunci
            // selama pembersihan, guard versi release anti-timpa
            // asset, origin pada popup/izin/auth + password
            // dimasking, ikon custom menolak host privat/redirect
            // privat/downgrade HTTPS, cek update gagal tidak
            // mengunci 24 jam + batas ukuran unduhan.
            // Batasan crash v0.5.0 tetap: R8/shrink mati dan native
            // lib diekstrak (perilaku v0.5.1 yang terbukti jalan di
            // HP user). In-app update + signing release tetap, jadi
            // update dari v0.5.3 bisa menimpa tanpa uninstall.
            versionCode = 11
            versionName = "0.5.4"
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
            // R8 + shrinkResources DIMATIKAN di hotfix 0.5.1.
            // v0.5.0 crash native saat membuka profil; R8 adalah
            // salah satu dari dua variabel yang berubah dari
            // v0.4.0 (consumer rules GeckoView 128 tidak menjaga
            // semua kelas JNI/refleksi, mis. SnakeYAML). Keselamatan
            // runtime di atas ukuran dex; optimasi dicoba lagi
            // terpisah dengan tes HP, bukan di hotfix.
            isMinifyEnabled = false
            isShrinkResources = false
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
            // useLegacyPackaging=true: kembali ke perilaku v0.4.0,
            // .so terkompres di APK dan diekstrak Android saat
            // install (extractNativeLibs=true di manifest gecko).
            // v0.5.0 memuat libxul langsung dari base.apk dan crash
            // native di HP user; variabel kedua yang dikembalikan.
            // Tradeoff: unduhan turun lagi ke ~88 MiB, ukuran
            // terinstall naik lagi (~235 MiB + data). Ukuran
            // dikorbankan demi runtime yang terbukti jalan.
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
