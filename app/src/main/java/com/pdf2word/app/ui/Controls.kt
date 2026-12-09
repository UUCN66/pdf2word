package com.pdf2word.app.ui

import android.content.Context
import android.graphics.Typeface
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import com.pdf2word.app.R

internal fun Context.dpInt(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

/** 一行设置：「标签 + 右侧控件」。 */
object SettingsRow {

    fun build(ctx: Context, title: String, field: View): View {
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, ctx.dpInt(5), 0, ctx.dpInt(3))

        val label = TextView(ctx)
        label.text = title
        label.textSize = 13f
        label.setTextColor(ctx.getColor(R.color.ink2))
        row.addView(
            label,
            LinearLayout.LayoutParams(ctx.dpInt(66), LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        row.addView(field, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }
}

/** 下拉选择：带描边胶囊外观，右侧一个箭头。 */
class DropdownField(
    ctx: Context,
    items: List<String>,
    initial: Int,
    private val onChange: (Int) -> Unit
) : LinearLayout(ctx) {

    private val spinner = Spinner(ctx, Spinner.MODE_DROPDOWN)

    var selectedIndex: Int = initial
        private set

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ctx.getDrawable(R.drawable.bg_field)
        setPadding(ctx.dpInt(2), 0, ctx.dpInt(9), 0)

        val adapter = ArrayAdapter(ctx, R.layout.item_spinner, items)
        adapter.setDropDownViewResource(R.layout.item_spinner_dropdown)
        spinner.adapter = adapter
        spinner.background = null
        spinner.gravity = Gravity.CENTER_VERTICAL
        addView(spinner, LayoutParams(0, ctx.dpInt(36), 1f))

        val arrow = TextView(ctx)
        arrow.text = "\u25BE"
        arrow.textSize = 11f
        arrow.setTextColor(ctx.getColor(R.color.ink3))
        addView(arrow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        spinner.setSelection(initial, false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                selectedIndex = position
                onChange(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }
}

/** 数字输入：右侧固定单位，默认值由调用方给出。 */
class NumberField(ctx: Context, initial: Int, unit: String) : LinearLayout(ctx) {

    val edit = EditText(ctx)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ctx.getDrawable(R.drawable.bg_field)
        setPadding(ctx.dpInt(9), 0, ctx.dpInt(10), 0)

        edit.inputType = InputType.TYPE_CLASS_NUMBER
        edit.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(2))
        edit.isSingleLine = true
        edit.setText(initial.toString())
        edit.background = null
        edit.textSize = 13f
        edit.setTextColor(ctx.getColor(R.color.ink))
        edit.gravity = Gravity.CENTER_VERTICAL
        edit.setPadding(0, 0, 0, 0)
        addView(edit, LayoutParams(0, ctx.dpInt(36), 1f))

        val suffix = TextView(ctx)
        suffix.text = unit
        suffix.textSize = 12f
        suffix.setTextColor(ctx.getColor(R.color.ink2))
        addView(suffix)
    }

    /** 0–60mm 之间的整数，越界或空值时回落到 def。 */
    fun value(def: Int): Int =
        edit.text.toString().trim().toIntOrNull()?.coerceIn(0, 60) ?: def
}
