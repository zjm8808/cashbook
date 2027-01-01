package com.doubao.cashbook

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

class FlowPage(private val act: MainActivity) {

    val root: View
    private val prefs = act.prefs
    private var bookId = prefs.bookId
    private var month = AddPage.today().substring(0, 7)
    private var selected = AddPage.today()

    private lateinit var monthLabel: TextView
    private lateinit var calendarBox: LinearLayout
    private lateinit var daySummary: TextView
    private lateinit var listBox: LinearLayout
    private val dayMap = HashMap<String, Pair<Double, Double>>()

    init {
        val scroll = ScrollView(act)
        scroll.setBackgroundColor(C_BG)
        val box = act.col()
        box.setPadding(act.dp(12), act.dp(10), act.dp(12), act.dp(16))

        // 月份切换
        val head = act.row()
        head.mlp(bottom = 10)
        val prev = act.tv("‹", 24f, C_TEXT, true)
        prev.setPadding(act.dp(14), 0, act.dp(14), 0)
        prev.setOnClickListener { changeMonth(-1) }
        val next = act.tv("›", 24f, C_TEXT, true)
        next.setPadding(act.dp(14), 0, act.dp(14), 0)
        next.setOnClickListener { changeMonth(1) }
        monthLabel = act.tv(month, 16f, C_TEXT, true)
        monthLabel.gravity = Gravity.CENTER
        head.addView(prev)
        head.addView(monthLabel.linearWeight(1f))
        head.addView(next)
        val todayBtn = act.tv("今天", 12.5f, C_PRIMARY)
        todayBtn.setPadding(act.dp(10), act.dp(4), act.dp(2), act.dp(4))
        todayBtn.setOnClickListener {
            month = AddPage.today().substring(0, 7)
            selected = AddPage.today()
            load()
        }
        head.addView(todayBtn)
        box.addView(head)

        // 日历卡片
        val calCard = act.cardBox(10)
        calCard.mlp(bottom = 10)
        val week = act.row()
        listOf("一", "二", "三", "四", "五", "六", "日").forEach { w ->
            val t = act.tv(w, 12f, C_SUB)
            t.gravity = Gravity.CENTER
            t.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            week.addView(t)
        }
        calCard.addView(week.mlp(bottom = 6))
        calendarBox = act.col()
        calCard.addView(calendarBox)
        box.addView(calCard)

        // 当日摘要
        daySummary = act.tv("", 13f, C_SUB)
        daySummary.mlp(bottom = 8)
        box.addView(daySummary)

        listBox = act.col()
        box.addView(listBox)

        scroll.addView(box)
        root = scroll
    }

    fun onShow() {
        bookId = prefs.bookId
        selected = AddPage.today()
        month = selected.substring(0, 7)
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
            calendarBox.removeAllViews()
            listBox.removeAllViews()
            daySummary.text = "请先在「记账」页选择账本"
            return
        }
        act.lifecycleScope.launch {
            try {
                val d = Api.calendar(bookId, month)
                dayMap.clear()
                val days = d.optJSONArray("days") ?: JSONArray()
                for (i in 0 until days.length()) {
                    val o = days.getJSONObject(i)
                    dayMap[o.optString("day")] = Pair(o.optDouble("outSum"), o.optDouble("inSum"))
                }
                renderCalendar()
                loadDay()
            } catch (e: Exception) {
                act.toast(e.message ?: "读取日历失败")
            }
        }
    }

    private fun renderCalendar() {
        calendarBox.removeAllViews()
        val p = month.split("-")
        val year = p[0].toInt()
        val mon = p[1].toInt() - 1
        val cal = Calendar.getInstance()
        cal.set(year, mon, 1)
        // 周一为第一列
        var firstDow = cal.get(Calendar.DAY_OF_WEEK) - 1 // 周日=0
        if (firstDow == 0) firstDow = 7
        val leading = firstDow - 1
        val total = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        var dayNum = 1
        val cells = leading + total
        val rows = (cells + 6) / 7

        for (r in 0 until rows) {
            val row = act.row()
            row.mlp(bottom = 2)
            for (c in 0 until 7) {
                val idx = r * 7 + c
                val cell = act.col()
                cell.gravity = Gravity.CENTER
                val lp = LinearLayout.LayoutParams(0, act.dp(46), 1f)
                lp.marginStart = act.dp(1)
                lp.marginEnd = act.dp(1)
                cell.layoutParams = lp
                if (idx < leading || dayNum > total) {
                    row.addView(cell)
                    continue
                }
                val dStr = String.format("%s-%02d", month, dayNum)
                val num = act.tv(dayNum.toString(), 13f, if (dStr == selected) Color.WHITE else C_TEXT, dStr == selected)
                num.gravity = Gravity.CENTER
                cell.addView(num)
                val sums = dayMap[dStr]
                val sub = act.tv(
                    if (sums == null) "" else if (sums.first > 0) money(sums.first) else money(sums.second),
                    9.5f,
                    if (dStr == selected) Color.WHITE else if (sums != null && sums.first > 0) C_RED else C_GREEN
                )
                sub.gravity = Gravity.CENTER
                sub.mlp(top = 1)
                cell.addView(sub)
                cell.background = if (dStr == selected) act.round(C_PRIMARY, 10) else act.round(Color.TRANSPARENT, 10)
                val d = dStr
                cell.setOnClickListener {
                    selected = d
                    renderCalendar()
                    loadDay()
                }
                row.addView(cell)
                dayNum++
            }
            calendarBox.addView(row)
        }
    }

    private fun loadDay() {
        act.lifecycleScope.launch {
            try {
                val d = Api.flows(bookId, selected, selected, -1)
                val arr = d.optJSONArray("data") ?: JSONArray()
                val inSum = d.optDouble("totalIn", 0.0)
                val outSum = d.optDouble("totalOut", 0.0)
                daySummary.text = selected + "  支出 ¥" + money(outSum) + "   收入 ¥" + money(inSum)
                listBox.removeAllViews()
                if (arr.length() == 0) {
                    val empty = act.tv("这一天还没有记录", 13f, C_SUB)
                    empty.gravity = Gravity.CENTER
                    empty.mlp(top = 20)
                    listBox.addView(empty)
                    return@launch
                }
                val items = ArrayList<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items.sortByDescending { it.optInt("id") }
                items.forEach { o -> listBox.addView(flowRow(o)) }
            } catch (e: Exception) {
                act.toast(e.message ?: "读取流水失败")
            }
        }
    }

    private fun flowRow(o: JSONObject): View {
        val card = act.cardBox(12)
        card.mlp(bottom = 8)
        val row = act.row()
        val left = act.col()
        val name = o.optString("name").ifBlank { o.optString("industryType") }
        left.addView(act.tv(name, 15f, C_TEXT, true))
        val sub = listOf(o.optString("industryType"), o.optString("payType"))
            .filter { it.isNotBlank() }.joinToString(" · ")
        val invCount = o.optString("invoice").split(",").count { it.isNotBlank() }
        val subText = buildString {
            append(if (sub.isBlank()) o.optString("day") else sub)
            if (invCount > 0) append("  📎").append(invCount)
        }
        left.addView(act.tv(subText, 11.5f, C_SUB).mlp(top = 3))
        row.addView(left.linearWeight(1f))

        val type = o.optString("flowType")
        val amount = o.optDouble("money", 0.0)
        val color = when (type) {
            "收入" -> C_GREEN
            "支出" -> C_RED
            else -> C_SUB
        }
        val sign = when (type) {
            "收入" -> "+"
            "支出" -> "-"
            else -> ""
        }
        val amountView = act.tv(sign + money(amount), 16f, color, true)
        row.addView(amountView)
        card.addView(row)

        card.setOnClickListener { editDialog(o) }
        return card
    }

    private fun editDialog(o: JSONObject) {
        val box = act.col()
        box.setPadding(act.dp(20), act.dp(10), act.dp(20), act.dp(4))
        val moneyInput = act.et("金额", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        moneyInput.setText(o.optDouble("money", 0.0).toString())
        val nameInput = act.et("名称")
        nameInput.setText(o.optString("name"))
        val typeInput = act.et("类型（支出 / 收入 / 不计收支）")
        typeInput.setText(o.optString("flowType"))
        val categoryInput = act.et("分类")
        categoryInput.setText(o.optString("industryType"))
        val payInput = act.et("支付方式")
        payInput.setText(o.optString("payType"))
        val descInput = act.et("备注")
        descInput.setText(o.optString("description"))
        listOf(moneyInput, nameInput, typeInput, categoryInput, payInput, descInput).forEach {
            it.mlp(bottom = 8)
            box.addView(it)
        }

        // 小票：可加可删
        val invoices = o.optString("invoice").split(",").filter { it.isNotBlank() }.toMutableList()
        val invHead = act.row()
        invHead.mlp(top = 4)
        invHead.addView(act.tv("小票（" + invoices.size + "）", 12.5f, C_SUB).linearWeight(1f))
        val addInv = act.tv("＋ 加小票", 12.5f, C_PRIMARY)
        addInv.setPadding(act.dp(8), act.dp(2), 0, act.dp(2))
        addInv.setOnClickListener {
            act.takePhoto { list ->
                act.lifecycleScope.launch {
                    try {
                        val stamp = System.currentTimeMillis()
                        val files = list.mapIndexed { i, b -> Pair("receipt_" + stamp + "_" + (i + 1) + ".jpg", b) }
                        Api.uploadInvoice(bookId, o.optLong("id"), files, "image/jpeg")
                        act.toast("已加 " + files.size + " 张小票")
                        load()
                    } catch (e: Exception) {
                        act.toast(e.message ?: "上传失败")
                    }
                }
            }
        }
        invHead.addView(addInv)
        box.addView(invHead)

        invoices.forEach { name ->
            val r = act.row()
            r.setPadding(0, act.dp(4), 0, act.dp(4))
            r.addView(act.tv(name, 11f, C_TEXT).linearWeight(1f))
            val del = act.tv("删除", 12f, C_RED)
            del.setPadding(act.dp(10), act.dp(2), 0, act.dp(2))
            del.setOnClickListener {
                AlertDialog.Builder(act)
                    .setTitle("删除这张小票？")
                    .setMessage("Cashbook 网站上的这张图也会一起删掉，流水本身保留。")
                    .setPositiveButton("删除") { _, _ ->
                        act.lifecycleScope.launch {
                            try {
                                Api.deleteInvoice(bookId, o.optLong("id"), name)
                                act.toast("已删除")
                                load()
                            } catch (e: Exception) {
                                act.toast(e.message ?: "删除失败")
                            }
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            r.addView(del)
            box.addView(r)
        }
        if (invoices.isEmpty()) {
            box.addView(act.tv("还没有小票，点「＋ 加小票」拍照或选图", 11f, C_SUB).mlp(top = 2, bottom = 4))
        }

        AlertDialog.Builder(act)
            .setTitle("修改记录")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val payload = JSONObject()
                    .put("bookId", bookId)
                    .put("id", o.optLong("id"))
                    .put("day", o.optString("day"))
                    .put("flowType", typeInput.text.toString().trim())
                    .put("industryType", categoryInput.text.toString().trim())
                    .put("payType", payInput.text.toString().trim())
                    .put("name", nameInput.text.toString().trim())
                    .put("money", moneyInput.text.toString().toDoubleOrNull() ?: 0.0)
                    .put("description", descInput.text.toString().trim())
                    .put("attribution", o.optString("attribution"))
                act.lifecycleScope.launch {
                    try {
                        Api.updateFlow(payload)
                        act.toast("已保存")
                        load()
                    } catch (e: Exception) {
                        act.toast(e.message ?: "保存失败")
                    }
                }
            }
            .setNeutralButton("删除") { _, _ -> confirmDelete(o) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmDelete(o: JSONObject) {
        AlertDialog.Builder(act)
            .setTitle("删除这条记录？")
            .setMessage((o.optString("name").ifBlank { o.optString("industryType") }) + "  ¥" + money(o.optDouble("money", 0.0)))
            .setPositiveButton("删除") { _, _ ->
                act.lifecycleScope.launch {
                    try {
                        Api.deleteFlow(bookId, o.optLong("id"))
                        act.toast("已删除")
                        load()
                    } catch (e: Exception) {
                        act.toast(e.message ?: "删除失败")
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
