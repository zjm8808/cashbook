package com.doubao.cashbook

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** 每日支出走势（折线） */
class LineChartView(context: Context) : View(context) {

    private var values: List<Float> = emptyList()
    private var labels: List<String> = emptyList()

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C_PRIMARY
        strokeWidth = context.dp(2).toFloat()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1A2E6BE6 }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_PRIMARY }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C_LINE
        strokeWidth = context.dp(1).toFloat()
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C_SUB
        textSize = context.dp(10).toFloat()
    }

    fun setData(vals: List<Float>, days: List<String>) {
        values = vals
        labels = days
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val padTop = context.dp(12).toFloat()
        val padBottom = context.dp(16).toFloat()
        val usableH = h - padTop - padBottom
        val maxV = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)

        // 横向网格
        for (i in 0..2) {
            val y = padTop + usableH * i / 2f
            canvas.drawLine(0f, y, w, y, grid)
        }
        if (values.isEmpty()) {
            canvas.drawText("本月暂无支出", context.dp(8).toFloat(), h / 2, text)
            return
        }
        val stepX = if (values.size > 1) w / (values.size - 1) else w

        val path = Path()
        val fillPath = Path()
        values.forEachIndexed { i, v ->
            val x = stepX * i
            val y = padTop + usableH - (v / maxV) * usableH
            if (i == 0) {
                path.moveTo(x, y)
                fillPath.moveTo(x, h - padBottom)
                fillPath.lineTo(x, y)
            } else {
                path.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(stepX * (values.size - 1), h - padBottom)
        fillPath.close()
        canvas.drawPath(fillPath, fill)
        canvas.drawPath(path, line)

        values.forEachIndexed { i, v ->
            val x = stepX * i
            val y = padTop + usableH - (v / maxV) * usableH
            if (v > 0) canvas.drawCircle(x, y, context.dp(2).toFloat(), dot)
        }
        // 横向首尾日期标注
        if (labels.isNotEmpty()) {
            canvas.drawText(labels.first(), 0f, h - context.dp(3).toFloat(), text)
            val last = labels.last()
            canvas.drawText(last, w - text.measureText(last), h - context.dp(3).toFloat(), text)
        }
    }
}

/** 分类占比横条 */
class BarRow(context: Context, name: String, sum: Double, percent: Float, color: Int) : android.widget.LinearLayout(context) {

    init {
        orientation = VERTICAL
        setPadding(0, context.dp(5), 0, context.dp(5))

        val head = context.row()
        head.addView(context.tv(name, 13f, C_TEXT).linearWeight(1f))
        head.addView(context.tv("¥" + money(sum), 13f, C_SUB))
        addView(head)

        val track = android.widget.LinearLayout(context)
        track.orientation = android.widget.LinearLayout.HORIZONTAL
        track.background = context.round(C_FIELD, 6)
        track.layoutParams = android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, context.dp(8)
        )
        val inner = View(context)
        inner.background = context.round(color, 6)
        inner.layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.MATCH_PARENT, percent.coerceIn(2f, 100f))
        val rest = View(context)
        rest.layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.MATCH_PARENT, (100f - percent).coerceAtLeast(0.01f))
        track.addView(inner)
        track.addView(rest)
        addView(track)
    }
}
