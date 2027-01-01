package com.doubao.cashbook

import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class MePage(private val act: MainActivity) {

    val root: View
    private val prefs = act.prefs
    private var bookId = prefs.bookId

    private lateinit var accountBox: LinearLayout
    private lateinit var bookBox: LinearLayout
    private lateinit var mergeBox: LinearLayout
    private lateinit var backupPage: BackupPage
    private lateinit var pendingStatus: TextView
    private lateinit var pwdStatus: TextView
    private lateinit var syncBtn: TextView

    init {
        val scroll = ScrollView(act)
        scroll.setBackgroundColor(C_BG)
        val box = act.col()
        box.setPadding(act.dp(12), act.dp(12), act.dp(12), act.dp(16))

        accountBox = act.cardBox(14)
        accountBox.mlp(bottom = 10)
        box.addView(accountBox)

        val bookCard = act.cardBox(14)
        bookCard.mlp(bottom = 10)
        bookCard.addView(act.sectionTitle("账本").mlp(bottom = 8))
        bookBox = act.col()
        bookCard.addView(bookBox)
        val newBtn = act.tv("＋ 新建账本", 13f, C_PRIMARY)
        newBtn.setPadding(0, act.dp(8), 0, 0)
        newBtn.setOnClickListener { newBookDialog() }
        bookCard.addView(newBtn)
        box.addView(bookCard)

        val mergeCard = act.cardBox(14)
        mergeCard.mlp(bottom = 10)
        mergeCard.addView(act.sectionTitle("平账（收入/支出对冲）").mlp(bottom = 6))
        mergeCard.addView(act.tv("金额相同的支出与收入可以互相抵消，抵消后不计入收支统计。", 11.5f, C_SUB).mlp(bottom = 8))
        val scan = act.tv("扫描疑似对冲记录", 14f, Color.WHITE, true)
        scan.gravity = Gravity.CENTER
        scan.background = act.round(C_PRIMARY, 10)
        scan.setPadding(0, act.dp(11), 0, act.dp(11))
        scan.setOnClickListener { scanMerge() }
        mergeCard.addView(scan)
        mergeBox = act.col()
        mergeBox.mlp(top = 8)
        mergeCard.addView(mergeBox)
        box.addView(mergeCard)

        backupPage = BackupPage(act)
        box.addView(backupPage.root)

        val offCard = act.cardBox(14)
        offCard.mlp(bottom = 10)
        offCard.addView(act.sectionTitle("离线记账（待上传）").mlp(bottom = 6))
        offCard.addView(act.tv("没网的时候记的账先存在手机里，重新联网后自动上传，不用手动补。", 11.5f, C_SUB).mlp(bottom = 8))
        pendingStatus = act.tv("", 13f, C_PRIMARY, true)
        offCard.addView(pendingStatus.mlp(bottom = 6))
        pwdStatus = act.tv("", 11.5f, C_SUB)
        offCard.addView(pwdStatus.mlp(bottom = 8))
        syncBtn = act.tv("立即上传", 14f, Color.WHITE, true)
        syncBtn.gravity = Gravity.CENTER
        syncBtn.background = act.round(C_PRIMARY, 10)
        syncBtn.setPadding(0, act.dp(11), 0, act.dp(11))
        syncBtn.setOnClickListener {
            if (Api.token.isBlank()) {
                // 离线模式：先用本机记住的密码自动登录，登不上再回登录页手动登
                syncBtn.isEnabled = false
                syncBtn.text = "正在联网…"
                act.ensureOnline { ok ->
                    act.runOnUiThread {
                        syncBtn.isEnabled = true
                        if (ok) {
                            refreshPending()
                            act.autoSyncOffline()
                        } else {
                            act.logout()
                        }
                    }
                }
                return@setOnClickListener
            }
            if (OfflineSync.pendingCount(act) == 0) {
                act.toast("手机里没有待上传的记账")
                return@setOnClickListener
            }
            syncBtn.text = "上传中…"
            syncBtn.isEnabled = false
            act.autoSyncOffline {
                act.runOnUiThread {
                    syncBtn.isEnabled = true
                    refreshPending()
                }
            }
        }
        offCard.addView(syncBtn)
        box.addView(offCard)

        val about = act.cardBox(14)
        about.addView(act.tv("记账本 v" + com.doubao.cashbook.BuildConfig.VERSION_NAME, 13f, C_TEXT, true))
        about.addView(act.tv("连接群晖 Cashbook · 数据只存在你自己的服务器上", 11.5f, C_SUB).mlp(top = 4))
        val upd = act.tv("检查更新", 13f, C_PRIMARY)
        upd.setPadding(0, act.dp(12), 0, 0)
        upd.setOnClickListener { Updater.checkAndOffer(act, silent = false) }
        about.addView(upd)
        val logout = act.tv("退出登录", 13f, C_RED)
        logout.setPadding(0, act.dp(12), 0, 0)
        logout.setOnClickListener {
            AlertDialog.Builder(act)
                .setTitle("退出登录？")
                .setMessage("账本数据不会被删除，只是本机不再保存登录状态。")
                .setPositiveButton("退出") { _, _ -> act.logout() }
                .setNegativeButton("取消", null)
                .show()
        }
        about.addView(logout)
        box.addView(about)

        scroll.addView(box)
        root = scroll
    }

    fun onShow() {
        bookId = prefs.bookId
        renderAccount()
        loadBooks()
        backupPage.onShow()
        refreshPending()
    }

    fun refreshPending() {
        if (!::pendingStatus.isInitialized) return
        val n = OfflineSync.pendingCount(act)
        if (Api.token.isBlank()) {
            pendingStatus.text = "离线模式（还没登录）：已存 " + n + " 条，联网后会自动登录并上传"
            pendingStatus.setTextColor(C_PRIMARY)
            syncBtn.text = "去登录"
        } else {
            pendingStatus.text = if (n == 0) "手机里没有待上传的记账" else "手机里有 " + n + " 条待上传，联网后会自动传到 Cashbook"
            pendingStatus.setTextColor(if (n == 0) C_SUB else C_PRIMARY)
            syncBtn.text = "立即上传"
        }
        if (!::pwdStatus.isInitialized) return
        val remembered = !SecureStore.loadPass(act).isNullOrBlank()
        pwdStatus.text = if (remembered)
            "本机已记住登录：断网也能进，恢复网络会自动登录并上传"
        else
            "本机还没记住登录：请到登录页输入一次密码，之后就不用再输了"
        pwdStatus.setTextColor(if (remembered) C_SUB else C_PRIMARY)
    }

    private fun renderAccount() {
        accountBox.removeAllViews()
        accountBox.addView(act.sectionTitle("账号").mlp(bottom = 8))
        val userRow = act.row()
        userRow.addView(act.tv("Cashbook 用户", 14f, C_TEXT).linearWeight(1f))
        userRow.addView(act.tv(prefs.username.ifBlank { "-" }, 14f, C_SUB))
        accountBox.addView(userRow)

        val serverRow = act.row()
        serverRow.mlp(top = 10)
        serverRow.addView(act.tv("桥接服务地址", 14f, C_TEXT).linearWeight(1f))
        val addr = act.tv(prefs.base, 12f, C_PRIMARY)
        addr.setOnClickListener { editServer() }
        serverRow.addView(addr)
        accountBox.addView(serverRow)
    }

    private fun editServer() {
        val input = act.et("http://kx8808.asia:8092")
        input.setText(prefs.base)
        AlertDialog.Builder(act)
            .setTitle("桥接服务地址")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val v = input.text.toString().trim().trimEnd('/')
                if (v.isNotEmpty()) {
                    prefs.base = v
                    Api.base = v
                    renderAccount()
                    act.toast("已保存，地址异常时请重新登录")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun loadBooks() {
        act.lifecycleScope.launch {
            try {
                val arr = Api.books()
                bookBox.removeAllViews()
                if (arr.length() == 0) {
                    bookBox.addView(act.tv("还没有账本", 13f, C_SUB))
                    return@launch
                }
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val bid = o.optString("bookId")
                    val name = o.optString("bookName")
                    val row = act.row()
                    row.setPadding(0, act.dp(8), 0, act.dp(8))
                    val t = act.tv(if (bid == bookId) "● " + name else "○ " + name, 14f, if (bid == bookId) C_PRIMARY else C_TEXT,
                        bid == bookId)
                    row.addView(t.linearWeight(1f))
                    if (bid != bookId) {
                        row.setOnClickListener {
                            bookId = bid
                            prefs.bookId = bid
                            prefs.bookName = name
                            act.toast("已切换到「" + name + "」")
                            loadBooks()
                        }
                    } else {
                        row.addView(act.tv("当前", 12f, C_PRIMARY))
                    }
                    bookBox.addView(row)
                }
            } catch (e: OfflineException) {
                // 没网时不打断：沿用上次的账本列表，实在没有就给一句提示
                if (bookBox.childCount == 0) {
                    bookBox.addView(act.tv("现在没网，账本列表要联网才能刷新（记账照常可以）", 12.5f, C_SUB))
                }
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
                        prefs.bookId = b.optString("bookId")
                        prefs.bookName = name
                        bookId = prefs.bookId
                        act.toast("已创建并切换")
                        loadBooks()
                    } catch (e: Exception) {
                        act.toast(e.message ?: "新建失败")
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun scanMerge() {
        if (bookId.isBlank()) {
            act.toast("请先选择账本")
            return
        }
        mergeBox.removeAllViews()
        act.lifecycleScope.launch {
            try {
                val arr = Api.mergeAuto(bookId)
                if (arr.length() == 0) {
                    mergeBox.addView(act.tv("没有找到金额相同的对冲记录", 12.5f, C_SUB))
                    return@launch
                }
                for (i in 0 until arr.length()) {
                    val pair = arr.getJSONObject(i)
                    val out = pair.optJSONObject("out") ?: continue
                    val inc = pair.optJSONObject("in") ?: continue
                    val row = act.row()
                    row.setPadding(0, act.dp(8), 0, act.dp(8))
                    val label = act.tv(
                        "支出 " + out.optString("name").ifBlank { out.optString("industryType") } + " ¥" + money(out.optDouble("money", 0.0)) +
                            "\n收入 " + inc.optString("name").ifBlank { inc.optString("industryType") } + " ¥" + money(inc.optDouble("money", 0.0)),
                        12.5f, C_TEXT
                    )
                    row.addView(label.linearWeight(1f))
                    val btn = act.tv("抵消", 13f, Color.WHITE, true)
                    btn.background = act.round(C_ACCENT, 8)
                    btn.setPadding(act.dp(12), act.dp(6), act.dp(12), act.dp(6))
                    btn.setOnClickListener {
                        act.lifecycleScope.launch {
                            try {
                                Api.mergeConfirm(bookId, out.optLong("id"), inc.optLong("id"))
                                act.toast("已平账")
                                mergeBox.removeAllViews()
                            } catch (e: Exception) {
                                act.toast(e.message ?: "平账失败")
                            }
                        }
                    }
                    row.addView(btn)
                    mergeBox.addView(row)
                }
            } catch (e: Exception) {
                act.toast(e.message ?: "扫描失败")
            }
        }
    }
}

private val C_ACCENT = 0xFF2E9E5B.toInt()
