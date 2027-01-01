package com.doubao.cashbook

import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 我的 → 备份与恢复。
 * 备份：桥接把全部账本流水 + 小票图片打成一个 zip，存到手机 Download/记账本备份/，服务器上也自动留一份（保留最近 6 份）。
 * 恢复：从手机里的备份或服务器备份选一个，恢复到当前账本；只新增、不删除，重复的自动跳过。
 */
class BackupPage(private val act: MainActivity) {

    val root: View
    private val prefs = act.prefs
    private var bookId = prefs.bookId
    private lateinit var statusView: TextView
    private lateinit var serverBtn: TextView

    init {
        val card = act.cardBox(14)
        card.mlp(bottom = 10)
        card.addView(act.sectionTitle("备份与恢复").mlp(bottom = 6))
        card.addView(
            act.tv(
                "备份包里有全部账本的流水和小票图片，存到手机「Download/记账本备份/」，服务器上也会保留最近 6 份。",
                11.5f, C_SUB
            ).mlp(bottom = 10)
        )

        val backupBtn = act.tv("备份到手机", 14f, Color.WHITE, true)
        backupBtn.gravity = Gravity.CENTER
        backupBtn.background = act.round(C_PRIMARY, 10)
        backupBtn.setPadding(0, act.dp(11), 0, act.dp(11))
        backupBtn.setOnClickListener { doBackup() }
        card.addView(backupBtn)

        val phoneBtn = act.tv("从手机备份恢复", 14f, C_PRIMARY, true)
        phoneBtn.gravity = Gravity.CENTER
        phoneBtn.background = act.round(C_FIELD, 10)
        phoneBtn.setPadding(0, act.dp(11), 0, act.dp(11))
        phoneBtn.setOnClickListener { restoreFromPhone() }
        card.addView(phoneBtn.mlp(top = 8))

        serverBtn = act.tv("服务器备份", 14f, C_PRIMARY, true)
        serverBtn.gravity = Gravity.CENTER
        serverBtn.background = act.round(C_FIELD, 10)
        serverBtn.setPadding(0, act.dp(11), 0, act.dp(11))
        serverBtn.setOnClickListener { restoreFromServer() }
        card.addView(serverBtn.mlp(top = 8))

        statusView = act.tv("", 11.5f, C_SUB)
        card.addView(statusView.mlp(top = 10))

        root = card
    }

    fun onShow() {
        bookId = prefs.bookId
        renderStatus()
    }

    private fun renderStatus() {
        val phone = try {
            BackupFiles.list(act).size
        } catch (e: Exception) {
            0
        }
        val last = prefs.lastBackup
        val lastText = if (last > 0) timeText(last) else "还没备份过"
        statusView.text = "上次备份：$lastText　·　手机里现有 $phone 份"
    }

    // ---------- 备份 ----------

    private fun doBackup() {
        val dlg = progressDialog("正在打包流水和小票…")
        dlg.show()
        act.lifecycleScope.launch {
            try {
                val bytes = Api.backupZip(null, true)
                setText(dlg, "正在写入手机（" + sizeText(bytes.size.toLong()) + "）…")
                val name = BackupFiles.defaultName()
                val path = withContext(Dispatchers.IO) { BackupFiles.save(act, name, bytes) }
                prefs.lastBackup = System.currentTimeMillis()
                dismiss(dlg)
                renderStatus()
                AlertDialog.Builder(act)
                    .setTitle("备份完成")
                    .setMessage("大小 " + sizeText(bytes.size.toLong()) + "\n保存位置：" + path +
                            "\n\n服务器上也留了一份，可在「服务器备份」里取回。")
                    .setPositiveButton("知道了", null)
                    .show()
            } catch (e: Exception) {
                dismiss(dlg)
                act.toast(e.message ?: "备份失败")
            }
        }
    }

    // ---------- 从手机恢复 ----------

    private fun restoreFromPhone() {
        val items = try {
            BackupFiles.list(act)
        } catch (e: Exception) {
            act.toast("读不到备份目录：" + (e.message ?: ""))
            return
        }
        if (items.isEmpty()) {
            act.toast("手机里还没有备份文件，先点「备份到手机」")
            return
        }
        val labels = items.map { it.name + "\n" + sizeText(it.size) + " · " + timeText(it.time) }.toTypedArray()
        AlertDialog.Builder(act)
            .setTitle("选择手机里的备份")
            .setItems(labels) { _, i ->
                val item = items[i]
                confirmRestore(item.name) { BackupFiles.read(act, item) }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 从服务器恢复 ----------

    private fun restoreFromServer() {
        act.lifecycleScope.launch {
            try {
                val arr: JSONArray = Api.serverBackups()
                if (arr.length() == 0) {
                    act.toast("服务器上还没有备份")
                    return@launch
                }
                val files = ArrayList<String>()
                val labels = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val f = o.optString("file")
                    if (f.isBlank()) continue
                    files.add(f)
                    labels.add(f + "\n" + sizeText(o.optLong("size")) + " · " + o.optString("createdAt"))
                }
                if (files.isEmpty()) {
                    act.toast("服务器上还没有备份")
                    return@launch
                }
                AlertDialog.Builder(act)
                    .setTitle("选择服务器上的备份（最近 " + files.size + " 份）")
                    .setItems(labels.toTypedArray()) { _, i ->
                        val f = files[i]
                        confirmRestore(f) { Api.downloadBackup(f) }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            } catch (e: Exception) {
                act.toast(e.message ?: "读取服务器备份失败")
            }
        }
    }

    // ---------- 恢复流程 ----------

    private fun confirmRestore(name: String, loader: suspend () -> ByteArray) {
        if (bookId.isBlank()) {
            act.toast("请先选择一个账本")
            return
        }
        val bookName = prefs.bookName.ifBlank { bookId }
        AlertDialog.Builder(act)
            .setTitle("恢复备份")
            .setMessage("把「" + name + "」恢复进账本「" + bookName + "」。\n\n· 只新增记录，不会删除现有数据\n· 重复的记录自动跳过（日期+金额+名称+分类+支付方式都一样才算重复）\n· 小票图片一起恢复")
            .setPositiveButton("开始恢复") { _, _ -> runRestore(loader) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun runRestore(loader: suspend () -> ByteArray) {
        val dlg = progressDialog("正在读取备份…")
        dlg.show()
        act.lifecycleScope.launch {
            try {
                val bytes = loader()
                setText(dlg, "正在写回服务器（" + sizeText(bytes.size.toLong()) + "），流水多时要等一两分钟…")
                val r = Api.restoreZip(bookId, bytes)
                dismiss(dlg)
                val errs = r.optJSONArray("errors")
                val errText = if (errs != null && errs.length() > 0) {
                    val sb = StringBuilder("\n\n部分未成功：")
                    for (i in 0 until minOf(errs.length(), 5)) sb.append("\n· ").append(errs.optString(i))
                    sb.toString()
                } else ""
                AlertDialog.Builder(act)
                    .setTitle("恢复完成")
                    .setMessage(
                        "备份里共 " + r.optInt("flows") + " 条\n新增 " + r.optInt("added") +
                                " 条，跳过重复 " + r.optInt("skipped") + " 条，失败 " + r.optInt("failed") + " 条" +
                                "\n小票恢复 " + r.optInt("invoices") + " 张" + errText
                    )
                    .setPositiveButton("知道了", null)
                    .show()
            } catch (e: Exception) {
                dismiss(dlg)
                act.toast(e.message ?: "恢复失败")
            }
        }
    }

    // ---------- 小工具 ----------

    private var progressText: TextView? = null

    private fun progressDialog(msg: String): AlertDialog {
        val box = act.col()
        box.setPadding(act.dp(20), act.dp(20), act.dp(20), act.dp(18))
        val t = act.tv(msg, 14f, C_TEXT)
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal)
        bar.isIndeterminate = true
        box.addView(t)
        box.addView(bar.mlp(top = 14))
        progressText = t
        return AlertDialog.Builder(act).setView(box).setCancelable(false).create()
    }

    private fun setText(dlg: AlertDialog, s: String) {
        progressText?.text = s
    }

    private fun dismiss(dlg: AlertDialog) {
        try {
            dlg.dismiss()
        } catch (e: Exception) {
        }
    }

    private fun sizeText(b: Long): String =
        if (b >= 1024 * 1024) String.format("%.1f MB", b / 1048576.0) else (b / 1024).toString() + " KB"

    private fun timeText(ms: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))
}
