package com.doubao.cashbook

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

val C_PRIMARY = 0xFF2E6BE6.toInt()
val C_BG = 0xFFF4F6FA.toInt()
val C_CARD = Color.WHITE
val C_TEXT = 0xFF1B1D22.toInt()
val C_SUB = 0xFF8A8F99.toInt()
val C_RED = 0xFFE5484D.toInt()
val C_GREEN = 0xFF2E9E5B.toInt()
val C_LINE = 0xFFE7EAF0.toInt()
val C_FIELD = 0xFFF2F4F8.toInt()

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.round(color: Int, radius: Int = 12, strokeWidth: Int = 0, strokeColor: Int = Color.TRANSPARENT): GradientDrawable {
    val d = GradientDrawable()
    d.shape = GradientDrawable.RECTANGLE
    d.cornerRadius = dp(radius).toFloat()
    d.setColor(color)
    if (strokeWidth > 0) d.setStroke(dp(strokeWidth), strokeColor)
    return d
}

fun Context.tv(s: CharSequence, sp: Float = 14f, color: Int = C_TEXT, bold: Boolean = false): TextView {
    val t = TextView(this)
    t.text = s
    t.textSize = sp
    t.setTextColor(color)
    if (bold) t.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    t.includeFontPadding = false
    return t
}

fun Context.et(hint: String, inputType: Int = InputType.TYPE_CLASS_TEXT, singleLine: Boolean = true): EditText {
    val e = EditText(this)
    e.hint = hint
    e.textSize = 15f
    e.inputType = inputType
    e.isSingleLine = singleLine
    e.setPadding(dp(12), dp(9), dp(12), dp(9))
    e.background = round(C_FIELD, 10)
    if (singleLine) e.maxLines = 1
    return e
}

fun Context.cardBox(padding: Int = 14): LinearLayout {
    val l = LinearLayout(this)
    l.orientation = LinearLayout.VERTICAL
    l.setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    l.background = round(C_CARD, 14)
    return l
}

fun Context.row(gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout {
    val r = LinearLayout(this)
    r.orientation = LinearLayout.HORIZONTAL
    r.gravity = gravity
    return r
}

fun Context.col(): LinearLayout {
    val c = LinearLayout(this)
    c.orientation = LinearLayout.VERTICAL
    return c
}

fun View.mlp(width: Int = ViewGroup.LayoutParams.MATCH_PARENT, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
             top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0): View {
    val p = LinearLayout.LayoutParams(width, height)
    p.topMargin = context.dp(top)
    p.bottomMargin = context.dp(bottom)
    p.marginStart = context.dp(start)
    p.marginEnd = context.dp(end)
    layoutParams = p
    return this
}

fun View.linearWeight(w: Float): View {
    val p = layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT)
    p.weight = w
    p.width = 0
    layoutParams = p
    return this
}

/** 自动换行的标签容器 */
class FlowLayout(context: Context) : ViewGroup(context) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        var lineWidth = 0
        var lineHeight = 0
        var total = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            measureChild(child, widthMeasureSpec, heightMeasureSpec)
            val lp = child.layoutParams as MarginLayoutParams
            val cw = child.measuredWidth + lp.leftMargin + lp.rightMargin
            val ch = child.measuredHeight + lp.topMargin + lp.bottomMargin
            if (lineWidth + cw > width && lineWidth > 0) {
                total += lineHeight
                lineWidth = 0
                lineHeight = 0
            }
            lineWidth += cw
            lineHeight = maxOf(lineHeight, ch)
        }
        total += lineHeight
        setMeasuredDimension(width, total)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val width = r - l
        var x = 0
        var y = 0
        var lineHeight = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE) continue
            val lp = c.layoutParams as MarginLayoutParams
            val cw = c.measuredWidth + lp.leftMargin + lp.rightMargin
            val ch = c.measuredHeight + lp.topMargin + lp.bottomMargin
            if (x + cw > width && x > 0) {
                x = 0
                y += lineHeight
                lineHeight = 0
            }
            c.layout(x + lp.leftMargin, y + lp.topMargin, x + lp.leftMargin + c.measuredWidth, y + lp.topMargin + c.measuredHeight)
            x += cw
            lineHeight = maxOf(lineHeight, ch)
        }
    }

    override fun generateLayoutParams(attrs: android.util.AttributeSet?): LayoutParams =
        MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    override fun generateDefaultLayoutParams(): LayoutParams =
        MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    override fun checkLayoutParams(p: LayoutParams?): Boolean = p is MarginLayoutParams
}

/** 一颗可选中的圆角标签 */
fun Context.chip(label: String, selected: Boolean, marginRight: Int = 6, marginBottom: Int = 6): TextView {
    val t = tv(label, 13f, if (selected) Color.WHITE else C_TEXT, selected)
    t.setPadding(dp(12), dp(7), dp(12), dp(7))
    t.background = round(if (selected) C_PRIMARY else C_FIELD, 18)
    val lp = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    lp.rightMargin = dp(marginRight)
    lp.bottomMargin = dp(marginBottom)
    t.layoutParams = lp
    return t
}

fun Context.divider(): View {
    val v = View(this)
    v.setBackgroundColor(C_LINE)
    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    v.layoutParams = lp
    return v
}

fun Context.sectionTitle(s: String): TextView = tv(s, 13f, C_SUB, true)

fun money(v: Double): String {
    val neg = v < 0
    val s = String.format("%,.2f", Math.abs(v))
    return (if (neg) "-" else "") + s
}
