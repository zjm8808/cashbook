package com.doubao.cashbook

import android.app.AlertDialog
import android.app.DatePickerDialog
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
import java.io.IOException
import java.util.Calendar

class AddPage(private val act: MainActivity) {

    val root: View
    private val prefs = act.prefs

    private var flowType = "支出"
    private var bookId = prefs.bookId
    private var category = ""
    private var payType = ""
    private var day = today()
    private var photos = ArrayList<ByteArray>()

    private val amount = StringBuilder()
    private val categories = ArrayList<String>()
    private val payTypes = ArrayList<String>()
    private val pendingCats = ArrayList<String>()
    private val pendingPays = ArrayList<String>()

    private lateinit var amountView: TextView
    private lateinit var bookView: TextView
    private lateinit var categoryFlow: FlowLayout
    private lateinit var payFlow: FlowLayout
    private lateinit var photoList: FlowLayout
    private lateinit var dateChip: TextView
    private lateinit var photoChip: TextView
    private lateinit var todayOut: TextView
    private lateinit var todayIn: TextView
    private lateinit var monthOut: TextView
    private lateinit var nameInput: EditText
    private lateinit var descInput: EditText
    private lateinit var saveBtn: TextView
    private lateinit var toggleOut: TextView
    private lateinit var toggleIn: TextView
    private lateinit var toggleNo: TextView
    private lateinit var pendingBar: TextView

    init {
        val scroll = ScrollView(act)
        scroll.setBackgroundColor(C_BG)
        scroll.isFillViewport = true
        val box = act.col()
        box.setPadding(act.dp(12), act.dp(12), act.dp(12), act.dp(16))

        pendingBar = act.tv("", 12.5f, C_PRIMARY, true)
        pendingBar.gravity = Gravity.CENTER
        pendingBar.background = act.round(C_FIELD, 10)
        pendingBar.setPadding(act.dp(10), act.dp(9), act.dp(10), act.dp(9))
        pendingBar.mlp(bottom = 10)
        pendingBar.visibility = View.GONE
        pendingBar.setOnClickListener {
            if (Api.token.isBlank()) {
                act.ensureOnline { ok ->
                    if (ok) act.autoSyncOffline() else act.toast("自动登录没成功，请到「我的」页面登录一次")
                }
            } else {
                act.autoSyncOffline()
            }
        }
        box.addView(pendingBar)

        box.addView(summaryCard())
        box.addView(formCard())

        scroll.addView(box)
        root = scroll
    }

    /** 有离线暂存（或还没登录）时在顶部提示，联网后自动上传 */
    fun refreshPending() {
        val n = OfflineSync.pendingCount(act)
        val noLogin = Api.token.isBlank()
        if (n > 0 || noLogin) {
            pendingBar.visibility = View.VISIBLE
            pendingBar.text = if (noLogin)
                "离线模式（还没登录）· 已存 " + n + " 条 · 联网后会自动登录并上传"
            else "手机里有 " + n + " 条还没上传 · 点这里现在上传"
        } else {
            pendingBar.visibility = View.GONE
        }
    }

    /** 补传完成后刷新分类与今日汇总 */
    fun refreshAfterSync() {
        refreshPending()
        loadTypes()
        refreshSummary()
    }

    // ---------- 卡片 ----------

    private fun summaryCard(): View {
        val card = act.cardBox(14)
        card.mlp(bottom = 10)

        val head = act.row()
        bookView = act.tv("未选择账本", 15f, C_TEXT, true)
        head.addView(bookView.linearWeight(1f))
        val switchBtn = act.tv("切换 ›", 12.5f, C_PRIMARY)
        switchBtn.setPadding(act.dp(8), act.dp(4), 0, act.dp(4))
        switchBtn.setOnClickListener { chooseBook() }
        head.addView(switchBtn)
        card.addView(head)

        val stats = act.row()
        stats.mlp(top = 12)
        stats.addView(statCol("今日支出", C_RED).also { todayOut = it.second }.first.linearWeight(1f))
        stats.addView(statCol("今日收入", C_GREEN).also { todayIn = it.second }.first.linearWeight(1f))
        stats.addView(statCol("本月支出", C_TEXT).also { monthOut = it.second }.first.linearWeight(1f))
        card.addView(stats)
        return card
    }

    private fun statCol(label: String, color: Int): Pair<View, TextView> {
        val c = act.col()
        val v = act.tv("0.00", 16f, color, true)
        c.addView(act.tv(label, 11.5f, C_SUB))
        c.addView(v.mlp(top = 4))
        return Pair(c, v)
    }

    private fun formCard(): View {
        val card = act.cardBox(14)
        card.background = act.round(C_CARD, 14)

        // 支出/收入/不计收支 切换
        val toggle = act.row()
        toggle.background = act.round(C_FIELD, 10)
        toggle.setPadding(act.dp(3), act.dp(3), act.dp(3), act.dp(3))
        toggleOut = togglePill("支出")
        toggleIn = togglePill("收入")
        toggleNo = togglePill("不计收支")
        toggle.addView(toggleOut.linearWeight(1f))
        toggle.addView(toggleIn.linearWeight(1f))
        toggle.addView(toggleNo.linearWeight(1f))
        card.addView(toggle)

        // 金额
        val amountRow = act.row()
        amountRow.mlp(top = 14)
        amountView = act.tv("0.00", 34f, C_TEXT, true)
        amountRow.addView(amountView.linearWeight(1f))
        val clearBtn = act.tv("清空", 12.5f, C_SUB)
        clearBtn.setPadding(act.dp(10), act.dp(6), act.dp(2), act.dp(6))
        clearBtn.setOnClickListener {
            amount.setLength(0)
            renderAmount()
        }
        amountRow.addView(clearBtn)
        card.addView(amountRow)

        card.addView(keypad())

        // 分类
        card.addView(act.sectionTitle("分类").mlp(top = 14, bottom = 8))
        categoryFlow = FlowLayout(act)
        card.addView(categoryFlow)

        // 支付方式
        card.addView(act.sectionTitle("支付方式").mlp(top = 10, bottom = 8))
        payFlow = FlowLayout(act)
        card.addView(payFlow)

        // 备注
        card.addView(act.sectionTitle("名称 / 备注").mlp(top = 12, bottom = 8))
        nameInput = act.et("名称，如：午饭").also { it.mlp(bottom = 8) }
        descInput = act.et("备注（可不填）").also { it.mlp(bottom = 10) }
        card.addView(nameInput)
        card.addView(descInput)

        // 日期 / 小票
        val chips = act.row()
        chips.mlp(bottom = 14)
        dateChip = act.chip(dateLabel(), false, 8, 0)
        dateChip.setOnClickListener { pickDate() }
        photoChip = act.chip("＋ 小票", false, 8, 0)
        photoChip.setOnClickListener { pickPhoto() }
        photoChip.setOnLongClickListener {
            if (photos.isNotEmpty()) {
                photos.clear()
                renderPhotoChip()
                act.toast("已清空小票")
            } else {
                act.toast("点一下添加小票，可多张")
            }
            true
        }
        chips.addView(dateChip)
        chips.addView(photoChip)
        card.addView(chips)

        // 已附加的小票：逐张可删
        photoList = FlowLayout(act)
        photoList.mlp(bottom = 10)
        card.addView(photoList)

        saveBtn = act.tv("保存这一笔", 16f, Color.WHITE, true)
        saveBtn.gravity = Gravity.CENTER
        saveBtn.background = act.round(C_PRIMARY, 12)
        saveBtn.setPadding(0, act.dp(13), 0, act.dp(13))
        saveBtn.setOnClickListener { save() }
        card.addView(saveBtn)
        return card
    }

    private fun togglePill(text: String): TextView {
        val t = act.tv(text, 14f, C_SUB, false)
        t.gravity = Gravity.CENTER
        t.setPadding(0, act.dp(8), 0, act.dp(8))
        t.background = act.round(Color.TRANSPARENT, 8)
        t.setOnClickListener {
            flowType = text
            category = ""
            payType = ""
            renderToggle()
            loadTypes()
        }
        return t
    }

    private fun renderToggle() {
        // 三个方向：支出（红）/ 收入（绿）/ 不计收支（蓝，用于挂应收应付，不污染收支统计）
        val pills = arrayOf(
            Triple(toggleOut, "支出", C_RED),
            Triple(toggleIn, "收入", C_GREEN),
            Triple(toggleNo, "不计收支", C_PRIMARY)
        )
        for (p in pills) {
            val on = flowType == p.second
            p.first.setTextColor(if (on) Color.WHITE else C_SUB)
            p.first.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            p.first.background = act.round(if (on) p.third else Color.TRANSPARENT, 8)
        }
    }

    private fun keypad(): View {
        val grid = act.col()
        grid.mlp(top = 10)
        val rows = listOf(
            listOf("1", "2", "3", "⌫"),
            listOf("4", "5", "6", "00"),
            listOf("7", "8", "9", "."),
            listOf("0")
        )
        rows.forEach { keys ->
            val r = act.row()
            r.mlp(bottom = 6)
            keys.forEach { k ->
                val b = act.tv(k, 20f, C_TEXT, k == "⌫")
                b.gravity = Gravity.CENTER
                b.background = act.round(C_FIELD, 10)
                b.setPadding(0, act.dp(11), 0, act.dp(11))
                b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                b.setOnClickListener { onKey(k) }
                r.addView(b)
            }
            if (keys.size == 1) {
                // 0 占满，与其他键同宽
                val spacer = View(act)
                spacer.layoutParams = LinearLayout.LayoutParams(0, 1, 3f)
                r.addView(spacer)
            }
            grid.addView(r)
        }
        return grid
    }

    private fun onKey(k: String) {
        when (k) {
            "⌫" -> if (amount.isNotEmpty()) amount.deleteCharAt(amount.length - 1)
            "00" -> if (amount.isNotEmpty()) amount.append("00")
            "." -> if (!amount.contains(".")) amount.append(if (amount.isEmpty()) "0." else ".")
            else -> {
                if (amount.length >= 12) return
                if (amount.contains(".") && amount.toString().substringAfter(".").length >= 2) return
                if (amount.toString() == "0") amount.setLength(0)
                amount.append(k)
            }
        }
        renderAmount()
    }

    private fun renderAmount() {
        amountView.text = if (amount.isEmpty()) "0.00" else amount.toString()
    }

    // ---------- 数据 ----------

    fun onShow() {
        renderToggle()
        refreshPending()
        if (bookId.isBlank()) {
            loadBooks()
        } else {
            bookView.text = prefs.bookName.ifBlank { "账本" }
            loadTypes()
        }
        refreshSummary()
        if (OfflineSync.pendingCount(act) > 0) act.autoSyncOffline()
    }

    private fun loadBooks() {
        act.lifecycleScope.launch {
            try {
                val arr = Api.books()
                if (arr.length() == 0) {
                    bookView.text = "还没有账本，点「切换」新建"
                    return@launch
                }
                var found = false
                for (i in 0 until arr.length()) {
                    if (arr.getJSONObject(i).optString("bookId") == bookId) found = true
                }
                if (!found) {
                    val b = arr.getJSONObject(0)
                    bookId = b.optString("bookId")
                    prefs.bookId = bookId
                    prefs.bookName = b.optString("bookName")
                }
                bookView.text = prefs.bookName
                loadTypes()
                refreshSummary()
            } catch (e: OfflineException) {
                // 没网：用上次的账本名 + 缓存的分类，照样能记账
                bookView.text = prefs.bookName.ifBlank { "离线（账本待联网确认）" }
                loadTypes()
            } catch (e: Exception) {
                act.toast(e.message ?: "读取账本失败")
            }
        }
    }

    private fun loadTypes() {
        if (bookId.isBlank()) return
        act.lifecycleScope.launch {
            try {
                val d = Api.types(bookId)
                prefs.putTypesCache(bookId, d.toString())
                applyTypes(d)
            } catch (e: IOException) {
                // 离线：用上次缓存的分类，保证没网也能记账
                val cached = prefs.typesCache(bookId)
                if (cached.isNotBlank()) {
                    try {
                        applyTypes(JSONObject(cached))
                        return@launch
                    } catch (e2: Exception) {
                    }
                }
                act.toast("没网，而且还没有分类缓存，先在线打开一次")
            } catch (e: Exception) {
                act.toast(e.message ?: "读取分类失败")
            }
        }
    }

    private fun applyTypes(d: JSONObject) {
        val ind = d.optJSONObject("industry")
        val arr = ind?.optJSONArray(flowType) ?: JSONArray()
        categories.clear()
        for (i in 0 until arr.length()) categories.add(arr.optString(i))
        for (c in pendingCats) if (!categories.contains(c)) categories.add(c)

        payTypes.clear()
        val pa = d.optJSONArray("payTypes") ?: JSONArray()
        for (i in 0 until pa.length()) payTypes.add(pa.optString(i))
        for (p in pendingPays) if (!payTypes.contains(p)) payTypes.add(p)

        if (category.isNotBlank() && !categories.contains(category)) category = ""
        if (payType.isNotBlank() && !payTypes.contains(payType)) payType = ""
        renderCategories()
        renderPayTypes()
    }

    private val typeIndustry = "支出类型/收入类型"
    private val typePay = "支付方式/收款方式"

    private fun renderCategories() {
        categoryFlow.removeAllViews()
        categories.forEach { c ->
            val chip = act.chip(if (pendingCats.contains(c)) c + " ✳" else c, c == category)
            chip.setOnClickListener {
                category = c
                renderCategories()
            }
            chip.setOnLongClickListener {
                categoryMenu(c)
                true
            }
            categoryFlow.addView(chip)
        }
        val add = act.chip("＋ 自定义", false)
        add.setOnClickListener { addCategoryDialog() }
        categoryFlow.addView(add)
    }

    private fun renderPayTypes() {
        payFlow.removeAllViews()
        payTypes.forEach { p ->
            val chip = act.chip(if (pendingPays.contains(p)) p + " ✳" else p, p == payType)
            chip.setOnClickListener {
                payType = p
                renderPayTypes()
            }
            chip.setOnLongClickListener {
                payMenu(p)
                true
            }
            payFlow.addView(chip)
        }
        val add = act.chip("＋ 自定义", false)
        add.setOnClickListener { addPayDialog() }
        payFlow.addView(add)
    }

    // ---------- 分类/支付方式管理（直接改 Cashbook 数据，和网站同步） ----------

    private fun categoryMenu(name: String) {
        AlertDialog.Builder(act)
            .setTitle("分类「" + name + "」")
            .setItems(arrayOf("重命名（网站一起改）", "删除（记录并入其它分类）")) { _, which ->
                if (which == 0) renameDialog(name, true) else mergeDialog(name, true)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun payMenu(name: String) {
        AlertDialog.Builder(act)
            .setTitle("支付方式「" + name + "」")
            .setItems(arrayOf("重命名（网站一起改）", "删除（记录并入其它方式）")) { _, which ->
                if (which == 0) renameDialog(name, false) else mergeDialog(name, false)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun renameDialog(name: String, isCategory: Boolean) {
        val input = act.et("新的名字")
        input.setText(name)
        AlertDialog.Builder(act)
            .setTitle("重命名")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val v = input.text.toString().trim()
                if (v.isBlank() || v == name) return@setPositiveButton
                doTypeUpdate(if (isCategory) typeIndustry else typePay, name, v, isCategory)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun mergeDialog(name: String, isCategory: Boolean) {
        val all = if (isCategory) categories else payTypes
        val targets = all.filter { it != name }.toMutableList()
        if (!targets.contains("未分类")) targets.add("未分类")
        AlertDialog.Builder(act)
            .setTitle("把「" + name + "」的记录改成")
            .setItems(targets.toTypedArray()) { _, which ->
                doTypeUpdate(if (isCategory) typeIndustry else typePay, name, targets[which], isCategory)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun doTypeUpdate(type: String, oldValue: String, value: String, isCategory: Boolean) {
        act.lifecycleScope.launch {
            try {
                val n = Api.updateType(bookId, type, oldValue, value)
                act.toast("已改 " + n + " 条：" + oldValue + " → " + value)
                if (isCategory) {
                    pendingCats.remove(oldValue)
                    if (category == oldValue) category = value
                } else {
                    pendingPays.remove(oldValue)
                    if (payType == oldValue) payType = value
                }
                loadTypes()
                refreshSummary()
            } catch (e: Exception) {
                act.toast(e.message ?: "修改失败")
            }
        }
    }

    private fun addCategoryDialog() {
        val input = act.et("新分类名称")
        AlertDialog.Builder(act)
            .setTitle("自定义分类")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val v = input.text.toString().trim()
                if (v.isNotEmpty()) {
                    if (!pendingCats.contains(v)) pendingCats.add(v)
                    if (!categories.contains(v)) categories.add(v)
                    category = v
                    renderCategories()
                    act.toast("已选中，存一笔就会同步到网站")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun addPayDialog() {
        val input = act.et("新支付方式")
        AlertDialog.Builder(act)
            .setTitle("自定义支付方式")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val v = input.text.toString().trim()
                if (v.isNotEmpty()) {
                    if (!pendingPays.contains(v)) pendingPays.add(v)
                    if (!payTypes.contains(v)) payTypes.add(v)
                    payType = v
                    renderPayTypes()
                    act.toast("已选中，存一笔就会同步到网站")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun refreshSummary() {
        if (bookId.isBlank()) return
        act.lifecycleScope.launch {
            try {
                val d = Api.summary(bookId, day)
                val t = d.optJSONObject("today")
                val m = d.optJSONObject("month")
                todayOut.text = "¥" + money(t?.optDouble("outSum") ?: 0.0)
                todayIn.text = "¥" + money(t?.optDouble("inSum") ?: 0.0)
                monthOut.text = "¥" + money(m?.optDouble("outSum") ?: 0.0)
            } catch (e: Exception) {
                // 静默失败，避免打断记账
            }
        }
    }

    private fun chooseBook() {
        act.lifecycleScope.launch {
            try {
                val arr = Api.books()
                val names = Array(arr.length()) { arr.getJSONObject(it).optString("bookName") }
                val ids = Array(arr.length()) { arr.getJSONObject(it).optString("bookId") }
                val plus = names.size + 1
                val items = Array(plus) { i -> if (i < names.size) names[i] else "＋ 新建账本" }
                AlertDialog.Builder(act)
                    .setTitle("选择账本")
                    .setItems(items) { _, which ->
                        if (which < names.size) {
                            bookId = ids[which]
                            prefs.bookId = bookId
                            prefs.bookName = names[which]
                            bookView.text = names[which]
                            category = ""
                            payType = ""
                            loadTypes()
                            refreshSummary()
                        } else {
                            newBookDialog()
                        }
                    }
                    .show()
            } catch (e: Exception) {
                act.toast(e.message ?: "读取账本失败")
            }
        }
    }

    private fun newBookDialog() {
        val input = act.et("账本名称")
        AlertDialog.Builder(act)
            .setTitle("新建账本")
            .setView(input)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                act.lifecycleScope.launch {
                    try {
                        val b = Api.addBook(name)
                        bookId = b.optString("bookId")
                        prefs.bookId = bookId
                        prefs.bookName = name
                        bookView.text = name
                        loadTypes()
                    } catch (e: Exception) {
                        act.toast(e.message ?: "新建失败")
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 交互 ----------

    private fun pickDate() {
        val c = Calendar.getInstance()
        val parts = day.split("-")
        if (parts.size == 3) {
            c.set(parts[0].toInt(), parts[1].toInt() - 1, parts[2].toInt())
        }
        DatePickerDialog(act, { _, y, m, d ->
            day = String.format("%04d-%02d-%02d", y, m + 1, d)
            dateChip.text = dateLabel()
            refreshSummary()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun dateLabel(): String {
        val t = today()
        return if (day == t) "今天 " + day.substring(5) else day.substring(5)
    }

    private fun pickPhoto() {
        act.takePhoto { list ->
            photos.addAll(list)
            renderPhotoChip()
        }
    }

    private fun renderPhotoChip() {
        photoChip.text = when (photos.size) {
            0 -> "＋ 小票"
            else -> "＋ 小票（" + photos.size + "）"
        }
        photoList.removeAllViews()
        photos.forEachIndexed { i, _ ->
            val chip = act.chip("小票 " + (i + 1) + "  ✕", false)
            chip.setOnClickListener {
                photos.removeAt(i)
                renderPhotoChip()
                act.toast("已删掉这张小票")
            }
            photoList.addView(chip)
        }
    }

    private fun save() {
        if (bookId.isBlank()) {
            act.toast("请先选择账本")
            return
        }
        val value = amount.toString().toDoubleOrNull()
        if (value == null || value <= 0) {
            act.toast("请输入金额")
            return
        }
        if (category.isBlank()) {
            act.toast("请选择分类")
            return
        }
        val name = nameInput.text.toString().trim().ifBlank { category }
        val payload = JSONObject()
            .put("bookId", bookId)
            .put("day", day)
            .put("flowType", flowType)
            .put("industryType", category)
            .put("payType", payType)
            .put("name", name)
            .put("money", value)
            .put("description", descInput.text.toString().trim())
            .put("attribution", prefs.username)
        saveBtn.text = "保存中…"
        saveBtn.isEnabled = false
        val bookNameSnapshot = prefs.bookName
        act.lifecycleScope.launch {
            if (Api.token.isBlank()) {
                // 离线进入（还没登录）：直接存手机，登录后自动补传
                try {
                    PendingStore.save(act, payload, bookId, bookNameSnapshot, photos)
                    act.toast("离线模式：已存到手机，登录后自动上传（待上传 " + OfflineSync.pendingCount(act) + " 条）")
                    resetForm()
                    refreshPending()
                } catch (e2: Exception) {
                    act.toast("保存失败：" + (e2.message ?: ""))
                }
                saveBtn.text = "保存这一笔"
                saveBtn.isEnabled = true
                return@launch
            }
            try {
                val created = Api.addFlow(payload)
                val id = created.optLong("id")
                var photoMsg = ""
                if (photos.isNotEmpty() && id > 0) {
                    try {
                        val files = photos.mapIndexed { i, b -> Pair("receipt_" + id + "_" + (i + 1) + ".jpg", b) }
                        Api.uploadInvoice(bookId, id, files, "image/jpeg")
                    } catch (e: Exception) {
                        photoMsg = "（小票上传失败：" + (e.message ?: "") + "）"
                    }
                }
                act.toast("已记 " + flowType + " ¥" + money(value) + photoMsg)
                resetForm()
                loadTypes()
                refreshSummary()
            } catch (e: IOException) {
                // 没网 / 连不上桥接：先存手机里，等联网自动上传
                try {
                    PendingStore.save(act, payload, bookId, bookNameSnapshot, photos)
                    act.toast("现在没网，已存到手机 · 联网后自动上传（待上传 " + OfflineSync.pendingCount(act) + " 条）")
                    resetForm()
                    refreshPending()
                } catch (e2: Exception) {
                    act.toast("保存失败：" + (e2.message ?: ""))
                }
            } catch (e: Exception) {
                act.toast(e.message ?: "保存失败")
            } finally {
                saveBtn.text = "保存这一笔"
                saveBtn.isEnabled = true
            }
        }
    }

    private fun resetForm() {
        amount.setLength(0)
        renderAmount()
        nameInput.setText("")
        descInput.setText("")
        photos.clear()
        renderPhotoChip()
        pendingCats.clear()
        pendingPays.clear()
    }

    companion object {
        fun today(): String {
            val c = Calendar.getInstance()
            return String.format("%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
        }
    }
}
