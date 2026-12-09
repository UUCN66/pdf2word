package com.pdf2word.app.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.pdf2word.app.R

private fun Context.dpInt(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

/** 一行分段选择器（chips）。 */
class ChipRow(
    ctx: Context,
    private val options: List<String>,
    initial: Int,
    private val onChange: (Int) -> Unit
) : LinearLayout(ctx) {

    private val chips = ArrayList<TextView>()

    var selectedIndex: Int = initial
        private set

    init {
        orientation = HORIZONTAL
        options.forEachIndexed { i, text ->
            val tv = TextView(ctx)
            tv.text = text
            tv.gravity = Gravity.CENTER
            tv.textSize = 12.5f
            tv.isClickable = true
            tv.layoutParams = LinearLayout.LayoutParams(0, ctx.dpInt(32), 1f).apply {
                rightMargin = if (i < options.size - 1) ctx.dpInt(6) else 0
            }
            tv.setOnClickListener { pick(i) }
            addView(tv)
            chips.add(tv)
        }
        applyStyle()
    }

    fun pick(i: Int) {
        if (i == selectedIndex) return
        selectedIndex = i
        applyStyle()
        onChange(i)
    }

    private fun applyStyle() {
        chips.forEachIndexed { i, tv ->
            val on = i == selectedIndex
            tv.setBackgroundResource(if (on) R.drawable.bg_chip_on else R.drawable.bg_chip_off)
            tv.setTextColor(if (on) context.getColor(R.color.brand) else context.getColor(R.color.ink2))
            tv.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
    }
}

object SettingsRow {

    fun build(ctx: Context, title: String, chips: ChipRow): View {
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, ctx.dpInt(5), 0, ctx.dpInt(3))

        val label = TextView(ctx)
        label.text = title
        label.textSize = 13f
        label.setTextColor(ctx.getColor(R.color.ink2))
        row.addView(label, LinearLayout.LayoutParams(ctx.dpInt(62), LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(chips, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }
}
