package business.alaya.sanad.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** ألوان وأدوات بسيطة للشاشات (أسود وذهبي) */
object Ui {
    const val BG = 0xFF0E0E10.toInt()
    const val CARD = 0xFF1A1A1E.toInt()
    const val GOLD = 0xFFD4AF37.toInt()
    const val TEXT = 0xFFF2F2F2.toInt()
    const val MUTED = 0xFF9A9AA0.toInt()
    const val GREEN = 0xFF4CAF50.toInt()

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun text(c: Context, s: String, size: Float = 15f, color: Int = TEXT, bold: Boolean = false) =
        TextView(c).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            textDirection = View.TEXT_DIRECTION_RTL
        }

    fun button(c: Context, s: String, filled: Boolean = true, onClick: () -> Unit) = Button(c).apply {
        text = s
        isAllCaps = false
        textSize = 15f
        setTextColor(if (filled) BG else GOLD)
        background = GradientDrawable().apply {
            cornerRadius = dp(c, 12).toFloat()
            if (filled) setColor(GOLD) else {
                setColor(Color.TRANSPARENT)
                setStroke(dp(c, 1), GOLD)
            }
        }
        backgroundTintList = null
        setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8))
        setOnClickListener { onClick() }
    }

    fun card(c: Context) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12))
        background = GradientDrawable().apply {
            cornerRadius = dp(c, 16).toFloat()
            setColor(CARD)
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(c, 12) }
    }

    fun row(c: Context) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(0, dp(c, 6), 0, dp(c, 6))
    }

    fun goldTint() = ColorStateList.valueOf(GOLD)
}
