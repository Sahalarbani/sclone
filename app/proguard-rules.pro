# Sclone release (R8). Keep rules GeckoView datang dari consumer rules
# di AAR Mozilla (org.mozilla.geckoview) — jangan duplikasi longgar di
# sini, supaya dex benar-benar menyusut.

# Nama class slot dibangun dari string di MainActivity
# ("com.arbdevai.webclone.WebSlot<N>Activity"), jadi nama class-nya
# tidak boleh di-obfuscate. Komponen manifest memang entry point R8,
# keep eksplisit ini asuransi murah (20 subclass kosong).
-keep class com.arbdevai.webclone.WebSlot*Activity { *; }
-keep class com.arbdevai.webclone.WebViewActivity { *; }
-keep class com.arbdevai.webclone.MainActivity { *; }
-keep class com.arbdevai.webclone.WebCloneApp { *; }
-keep class com.arbdevai.webclone.UpdateFileProvider { *; }

# Metode native JNI GeckoView tidak boleh diganti namanya; consumer
# rules Mozilla sudah menjaga ini, baris ini pengaman tambahan.
-keepclasseswithmembernames class * {
    native <methods>;
}

-keepattributes Signature, InnerClasses, EnclosingMethod
-dontwarn org.mozilla.**

# SnakeYAML (transitif GeckoView) mereferensikan java.beans.* (API
# desktop, tidak ada di Android) dari jalur introspeksi yang tidak
# dipakai di Android. Tanpa ini R8 gagal "Missing classes"
# (CI 49136379355). dontwarn, bukan keep: class-nya memang tidak ada.
-dontwarn java.beans.**
-dontwarn org.yaml.snakeyaml.**

# Hotfix 0.5.1: R8 dimatikan. Aturan di bawah asuransi bila R8
# dinyalakan lagi nanti — seluruh GeckoView + SnakeYAML (diakses
# JNI/refleksi, consumer rules AAR 128 tidak lengkap) dijaga utuh.
-keep class org.mozilla.** { *; }
-keep class org.yaml.snakeyaml.** { *; }
