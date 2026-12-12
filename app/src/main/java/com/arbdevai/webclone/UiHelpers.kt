package com.arbdevai.webclone

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
     * Tile ikon layanan: logo brand asli di atas tile warna brand sangat
     * muda; ikon simbol putih di atas tile warna brand solid.
     */
    fun apply(tile: FrameLayout, icon: ImageView, service: Service?, cornerDp: Float = 14f) {
        val brand = Color.parseColor(service?.colorHex ?: "#64748B")
        val isBrand = service?.isBrandIcon == true
        val density = tile.resources.displayMetrics.density
        tile.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerDp * density
            setColor(if (isBrand) lighten(brand) else brand)
        }
        icon.setImageResource(service?.iconRes ?: R.drawable.ic_language)
        if (isBrand) icon.clearColorFilter() else icon.setColorFilter(Color.WHITE)
        icon.contentDescription = service?.name
    }

    /** Campur warna brand dengan putih (tile muda untuk logo asli). */
    fun lighten(color: Int): Int {
        val ratio = 0.88f
        fun mix(channel: Int) = (channel + (255 - channel) * ratio).toInt()
        return Color.rgb(
            mix(Color.red(color)),
            mix(Color.green(color)),
            mix(Color.blue(color)),
        )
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
    ) {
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
    ) {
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
        dialog.show()
    }
}
