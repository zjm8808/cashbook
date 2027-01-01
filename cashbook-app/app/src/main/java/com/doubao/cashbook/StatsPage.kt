package com.doubao.cashbook

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.Calendar

class StatsPage(private val act: MainActivity) {

    val root: View
    private val prefs = act.prefs
    private var bookId = prefs.bookId
    private var month = AddPage.today().substring(0, 7)

    private lateinit var monthLabel: TextView
    private lateinit var inView: TextView
    private lateinit var outView: TextView
    private lateinit var balanceView: TextView
    private lateinit var countView: TextView
    private lateinit var industryBox: LinearLayout
    private lateinit var payBox: LinearLayout
    private lateinit var chart: LineChartView

    private val palette = intArrayOf(
        0xFF2E6BE6.toInt(), 0xFFE5484D.toInt(), 0xFF2E9E5B.toInt(), 0xFFF5A623.toInt(),
        0xFF8E44AD.toInt(), 0xFF16A085.toInt(), 0xFFE67E22.toInt(), 0xFF607D8B.toInt()
    )

    init {
        val scroll = ScrollView(act)
        scroll.setBackgroundColor(C_BG)
        val box = act.col()
        box.setPadding(act.dp(12), act.dp(10), act.dp(12), act.dp(16))

        val head = act.row()
        head.mlp(bottom = 10)
        val prev = act.tv("‹", 24f, C_TEXT, true)
        prev.setPadding(act.dp(14), 0, act.dp(14), 0)
        prev.setOnClickListener { changeMonth(-1) }
        monthLabel = act.tv(month, 16f, C_TEXT, true)
        monthLabel.gravity = Gravity.CENTER
        val next = act.tv("›", 24f, C_TEXT, true)
        next.setPadding(act.dp(14), 0, act.dp(14), 0)
        next.setOnClickListener { changeMonth(1) }
        head.addView(prev)
        head.addView(monthLabel.linearWeight(1f))
        head.addView(next)
        box.addView(head)

        // 收支总览
        val total = act.cardBox(14)
        total.mlp(bottom = 10)
        val row = act.row()
        val inCol = act.col()
        inCol.addView(act.tv("收入", 12f, C_SUB))
        inView = act.tv("0.00", 17f, C_GREEN, true)
        inCol.addView(inView.mlp(top = 4))
        val outCol = act.col()
        outCol.addView(act.tv("支出", 12f, C_SUB))
        outView = act.tv("0.00", 17f, C_RED, true)
        outCol.addView(outView.mlp(top = 4))
        val balCol = act.col()
        balCol.addView(act.tv("结余", 12f, C_SUB))
        balanceView = act.tv("0.00", 17f, C_TEXT, true)
        balCol.addView(balanceView.mlp(top = 4))
        row.addView(inCol.linearWeight(1f))
        row.addView(outCol.linearWeight(1f))
        row.addView(balCol.linearWeight(1f))
        total.addView(row)
        countView = act.tv("", 11.5f, C_SUB)
        countView.mlp(top = 10)
        total.addView(countView)
        box.addView(total)

        // 每日趋势
        val trend = act.cardBox(14)
        trend.mlp(bottom = 10)
        trend.addView(act.sectionTitle("每日支出走势").mlp(bottom = 8))
        chart = LineChartView(act)
        chart.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, act.dp(120))
        trend.addView(chart)
        box.addView(trend)

        // 分类
        val cat = act.cardBox(14)
        cat.mlp(bottom = 10)
        cat.addView(act.sectionTitle("分类占比").mlp(bottom = 6))
        industryBox = act.col()
        cat.addView(industryBox)
        box.addView(cat)

        // 支付方式
        val pay = act.cardBox(14)
        pay.addView(act.sectionTitle("支付方式").mlp(bottom = 6))
        payBox = act.col()
        pay.addView(payBox)
        box.addView(pay)

        scroll.addView(box)
        root = scroll
    }

    fun onShow() {
        bookId = prefs.bookId
        load()
    }

    private fun changeMonth(delta: Int) {
        val p = month.split("-")
        val c = Calendar.getInstance()
        c.set(p[0].toInt(), p[1].toInt() - 1, 1)
        c.add(Calendar.MONTH, delta)
        month = String.format("%04d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1)
        load()
    }

    private fun load() {
        monthLabel.text = month
        if (bookId.isBlank()) {
            countView.text = "请先在「记账」页选择账本"
            return
        }
        act.lifecycleScope.launch {
            try {
                val d = Api.stats(bookId, month)
                val inSum = d.optDouble("inSum", 0.0)
                val outSum = d.optDouble("outSum", 0.0)
                val bal = d.optDouble("balance", 0.0)
                inView.text = "¥" + money(inSum)
                outView.text = "¥" + money(outSum)
                balanceView.text = "¥" + money(bal)
                balanceView.setTextColor(if (bal >= 0) C_TEXT else C_RED)
                countView.text = month + " 共 " + d.optInt("count", 0) + " 笔记录（已平账记录不计入）"

                renderBars(industryBox, d.optJSONArray("industry"), outSum + inSum)
                renderBars(payBox, d.optJSONArray("payType"), outSum + inSum)

                val days = d.optJSONArray("days") ?: JSONArray()
                val values = ArrayList<Float>()
                val labels = ArrayList<String>()
                for (i in 0 until days.length()) {
                    val o = days.getJSONObject(i)
                    values.add((o.optDouble("outSum", 0.0)).toFloat())
                    labels.add(o.optString("day").takeLast(2))
                }
                chart.setData(values, labels)
            } catch (e: Exception) {
                act.toast(e.message ?: "读取统计失败")
            }
        }
    }

    private fun renderBars(box: LinearLayout, arr: JSONArray?, total: Double) {
        box.removeAllViews()
        if (arr == null || arr.length() == 0) {
            box.addView(act.tv("暂无数据", 12.5f, C_SUB))
            return
        }
        val n = minOf(arr.length(), 8)
        for (i in 0 until n) {
            val o = arr.getJSONObject(i)
            val sum = o.optDouble("sum", 0.0)
            val percent = if (total > 0) (sum / total * 100).toFloat() else 0f
            box.addView(BarRow(act, o.optString("name"), sum, percent, palette[i % palette.size]))
        }
    }
}
