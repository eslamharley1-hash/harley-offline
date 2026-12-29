package com.harley.offline

import android.content.Context
import android.graphics.drawable.GradientDrawable

object Style {

    class T(
        val name: String,
        val bg: Int,
        val bar: Int,
        val accent: Int,
        val mine: Int,
        val other: Int,
        val text: Int,
        val dim: Int
    )

    val themes = listOf(
        T("ملكي أحمر", 0xFF07070A.toInt(), 0xFF0E0E14.toInt(), 0xFFE7C36A.toInt(), 0xFFB3122E.toInt(), 0xFF1B1B22.toInt(), 0xFFF2F2F5.toInt(), 0xFF8B8B96.toInt()),
        T("أسود ودهبي", 0xFF000000.toInt(), 0xFF101010.toInt(), 0xFFD4AF37.toInt(), 0xFF8A6D1F.toInt(), 0xFF181818.toInt(), 0xFFF5F5F5.toInt(), 0xFF9A9A9A.toInt()),
        T("أزرق ليلي", 0xFF060A14.toInt(), 0xFF0C1424.toInt(), 0xFF6FA8FF.toInt(), 0xFF1E4D8F.toInt(), 0xFF141C2B.toInt(), 0xFFEDF2FF.toInt(), 0xFF8FA0BF.toInt()),
        T("أخضر غامق", 0xFF06100A.toInt(), 0xFF0B1A12.toInt(), 0xFF7FD1A0.toInt(), 0xFF1F5E3A.toInt(), 0xFF12211A.toInt(), 0xFFE9FFF1.toInt(), 0xFF8FBFA5.toInt()),
        T("بنفسجي", 0xFF0B0714.toInt(), 0xFF140C22.toInt(), 0xFFC08BFF.toInt(), 0xFF4A2A7A.toInt(), 0xFF1B1229.toInt(), 0xFFF3ECFF.toInt(), 0xFFA793BF.toInt())
    )

    val wallpapers = listOf(
        intArrayOf(0xFF07070A.toInt(), 0xFF1A0710.toInt()),
        intArrayOf(0xFF000000.toInt(), 0xFF1C1503.toInt()),
        intArrayOf(0xFF060A14.toInt(), 0xFF10233F.toInt()),
        intArrayOf(0xFF06100A.toInt(), 0xFF0F2A1B.toInt()),
        intArrayOf(0xFF0B0714.toInt(), 0xFF241338.toInt()),
        intArrayOf(0xFF12060A.toInt(), 0xFF2A0A16.toInt())
    )

    fun theme(ctx: Context): T {
        val i = Prefs.i(ctx, "themeIdx", 0)
        return themes[if (i in themes.indices) i else 0]
    }

    fun fontSize(ctx: Context): Float = when (Prefs.i(ctx, "fontIdx", 1)) {
        0 -> 13f
        2 -> 18f
        else -> 15f
    }

    fun wallpaper(ctx: Context): GradientDrawable? {
        val i = Prefs.i(ctx, "wallIdx", -1)
        if (i < 0 || i >= wallpapers.size) return null
        val g = GradientDrawable(GradientDrawable.Orientation.TL_BR, wallpapers[i])
        return g
    }

    fun bubble(mine: Boolean, t: T): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(if (mine) t.mine else t.other)
        if (mine) {
            g.cornerRadii = floatArrayOf(28f, 28f, 28f, 28f, 28f, 28f, 8f, 8f)
        } else {
            g.cornerRadii = floatArrayOf(28f, 28f, 28f, 28f, 8f, 8f, 28f, 28f)
        }
        return g
    }
}
