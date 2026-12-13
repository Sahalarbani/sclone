package com.arbdevai.webclone

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.ViewOutlineProvider
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Helper UI bersama kedua flavor: tile ikon layanan + dialog berikon
 * (pengganti tombol teks standar AlertDialog Buat/Batal/Hapus/Izinkan).
 * Semua tombol di sini selalu berikon + label.
 */
object ServiceTile {

    /**
     * Tile ikon layanan. Logo asli berwarna (dan ikon situs custom)
     * mengisi penuh tile di atas latar putih berborder sangat muda,
     * ter-clip radius tile, supaya warna/gradasi aslinya terbaca dan
     * tidak tenggelam di tile warna brand. Ikon simbol fallback tetap
     * putih 28dp di atas tile warna brand solid.
     */
    fun apply(tile: FrameLayout, icon: ImageView, service: Service?, cornerDp: Float = 14f) {
        if (service?.isBrandIcon == true) {
            applyFullBleed(tile, icon, cornerDp)
            icon.setImageResource(service.iconRes)
        } else {
            applySymbol(tile, icon, service, cornerDp)
            icon.setImageResource(service?.iconRes ?: R.drawable.ic_language)
        }
        // Ikon tile dekoratif (audit S11): nama layanan/profil
        // selalu tampil sebagai teks di sebelahnya, jadi TalkBack
        // tidak perlu membacakan ikon ini lagi.
        icon.contentDescription = null
        icon.importantForAccessibility =
            View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /**
     * Tile profil: profil custom dengan ikon cache situsnya memakai
     * ikon itu full-bleed; selain itu sama seperti [apply].
     */
    fun applyProfile(
        tile: FrameLayout,
        icon: ImageView,
        service: Service?,
        customIcon: Bitmap?,
        cornerDp: Float = 14f,
    ) {
        if (customIcon != null) {
            applyFullBleed(tile, icon, cornerDp)
            icon.setImageBitmap(customIcon)
            icon.contentDescription = null
            icon.importantForAccessibility =
                View.IMPORTANT_FOR_ACCESSIBILITY_NO
        } else {
            apply(tile, icon, service, cornerDp)
        }
    }

    private fun applyFullBleed(tile: FrameLayout, icon: ImageView, cornerDp: Float) {
        val density = tile.resources.displayMetrics.density
        tile.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerDp * density
            setColor(Color.WHITE)
            setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#E5E7EB"))
        }
        // Clip isi tile (logo full-bleed) mengikuti radius tile.
        tile.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(
                    0, 0, view.width, view.height, cornerDp * density,
                )
            }
        }
        tile.clipToOutline = true
        resizeIcon(tile, icon, tileSizePx(tile))
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        icon.clearColorFilter()
    }

    private fun applySymbol(
        tile: FrameLayout,
        icon: ImageView,
        service: Service?,
        cornerDp: Float,
    ) {
        val brand = Color.parseColor(service?.colorHex ?: "#64748B")
        val density = tile.resources.displayMetrics.density
        tile.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerDp * density
            setColor(brand)
        }
        tile.clipToOutline = false
        // Simbol 28dp di tile 48dp (24dp di tile top bar 40dp).
        resizeIcon(tile, icon, tileSizePx(tile) * 28 / 48)
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        icon.setColorFilter(Color.WHITE)
    }

    private fun tileSizePx(tile: FrameLayout): Int {
        val size = tile.layoutParams?.width ?: 0
        return if (size > 0) {
            size
        } else {
            (48 * tile.resources.displayMetrics.density).toInt()
        }
    }

    private fun resizeIcon(tile: FrameLayout, icon: ImageView, sizePx: Int) {
        val params = icon.layoutParams as? FrameLayout.LayoutParams
            ?: FrameLayout.LayoutParams(sizePx, sizePx)
        params.width = sizePx
        params.height = sizePx
        params.gravity = Gravity.CENTER
        icon.layoutParams = params
    }
}

object IconDialogs {

    data class MenuItem(
        val iconRes: Int,
        val label: String,
        val destructive: Boolean = false,
        val action: () -> Unit,
    )

    /**
     * Menu bawah (bottom sheet) berikon, tema light — pengganti
     * PopupMenu yang ikonnya tidak tampil andal. Dialog ditempel ke
     * bawah layar selebar penuh; latar layout-nya bg_bottom_sheet.
     */
    fun showMenu(
        context: Context,
        title: String,
        subtitle: String? = null,
        items: List<MenuItem>,
    ): AlertDialog {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_menu, null)
        view.findViewById<TextView>(R.id.menu_title).text = title
        val subtitleView = view.findViewById<TextView>(R.id.menu_subtitle)
        if (subtitle.isNullOrBlank()) {
            subtitleView.visibility = View.GONE
        } else {
            subtitleView.text = subtitle
            subtitleView.visibility = View.VISIBLE
        }
        val container = view.findViewById<LinearLayout>(R.id.menu_items)
        val dialog = AlertDialog.Builder(context).setView(view).create()
        view.findViewById<View>(R.id.menu_close).setOnClickListener { dialog.dismiss() }
        for (item in items) {
            val row = LayoutInflater.from(context)
                .inflate(R.layout.item_menu, container, false)
            val icon = row.findViewById<ImageView>(R.id.menu_item_icon)
            val label = row.findViewById<TextView>(R.id.menu_item_label)
            icon.setImageResource(item.iconRes)
            label.text = item.label
            if (item.destructive) {
                val danger = context.getColor(R.color.danger)
                icon.setColorFilter(danger)
                label.setTextColor(danger)
            }
            row.contentDescription = item.label
            row.setOnClickListener {
                dialog.dismiss()
                item.action()
            }
            container.addView(row)
        }
        dialog.show()
        // Ukuran/gravitasi window diatur SESUDAH show supaya tidak
        // ditimpa layout bawaan AlertDialog.
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.BOTTOM)
            setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        return dialog
    }

    /**
     * Dialog konfirmasi berikon: ikon di lingkaran, judul, pesan, tombol
     * batal (ikon close) + tombol utama berikon. [onCancel] dipanggil juga
     * saat dialog dibatalkan lewat tombol Back / ketuk luar.
     */
    fun showConfirm(
        context: Context,
        iconRes: Int,
        title: String,
        message: String,
        positiveLabel: String,
        positiveIconRes: Int,
        destructive: Boolean = false,
        onCancel: (() -> Unit)? = null,
        onPositive: () -> Unit,
    ): AlertDialog {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_confirm, null)
        val icon = view.findViewById<ImageView>(R.id.confirm_icon)
        icon.setImageResource(iconRes)
        if (destructive) icon.setColorFilter(context.getColor(R.color.danger))
        view.findViewById<TextView>(R.id.confirm_title).text = title
        view.findViewById<TextView>(R.id.confirm_message).text = message
        val positive = view.findViewById<View>(R.id.confirm_positive)
        view.findViewById<TextView>(R.id.confirm_positive_label).text = positiveLabel
        view.findViewById<ImageView>(R.id.confirm_positive_icon)
            .setImageResource(positiveIconRes)
        if (destructive) {
            positive.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * context.resources.displayMetrics.density
                setColor(context.getColor(R.color.danger))
            }
        }
        var decided = false
        val dialog = AlertDialog.Builder(context).setView(view).create()
        view.findViewById<View>(R.id.confirm_cancel).setOnClickListener {
            decided = true
            dialog.dismiss()
            onCancel?.invoke()
        }
        positive.setOnClickListener {
            decided = true
            dialog.dismiss()
            onPositive()
        }
        dialog.setOnCancelListener {
            if (!decided) onCancel?.invoke()
        }
        // Tombol kustom: deskripsi aksesibilitas eksplisit.
        view.findViewById<View>(R.id.confirm_cancel).contentDescription =
            context.getString(R.string.cancel)
        positive.contentDescription = positiveLabel
        dialog.show()
        return dialog
    }
}
