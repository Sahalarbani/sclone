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
