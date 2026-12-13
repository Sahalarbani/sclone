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
            // 0.5.5-gecko: sisa audit v0.5.3 (batch disetujui user
            // 2026-12-14) — satu sesi profil hidup (back stack
            // dibatasi, sesi lama ditutup, login container tetap),
            // rotasi/rekreasi tidak memutus sesi + callback tertunda
            // diselesaikan, indikator loading runtime pertama,
            // cookie pihak ketiga diisolasi (dFPI) + indikator
            // http tidak aman, batas download/upload + bersih cache
            // upload, crash log ber-stack-trace teredaksi, aksesibi-
            // litas + bahasa UI pengguna, validasi dialog profil,
            // unit test + lint di CI, README/lisensi, CI dipin SHA
            // + job publish terpisah. Engine/toolchain/R8/
            // extractNativeLibs SENGAJA tidak disentuh (proyek
            // terpisah). Signing sama: update dari v0.5.4 mulus.
            versionCode = 12
            versionName = "0.5.5"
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

    // Lint jalan di CI (audit S9). checkDependencies=false: temuan
    // di dalam AAR GeckoView/AndroidX bukan milik repo ini dan tidak
    // bisa diperbaiki di sini; yang dijaga adalah kode + resource
    // sendiri. abortOnError tetap true supaya temuan error baru di
    // kode sendiri menggagalkan CI, bukan menumpuk diam-diam.
    lint {
        checkDependencies = false
        abortOnError = true
        warningsAsErrors = false
        // NotificationPermission berasal dari exoplayer bawaan
        // GeckoView, bukan kode aplikasi: Sclone tidak memposting
        // notifikasi apa pun. Menambah izin POST_NOTIFICATIONS
        // hanya untuk lint adalah permission creep.
        disable += "NotificationPermission"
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
    // Unit test logika murni (PureLogic) di JVM, jalan di CI.
    testImplementation("junit:junit:4.13.2")
}
