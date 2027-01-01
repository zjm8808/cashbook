package com.doubao.cashbook

import android.app.AlertDialog
import android.text.InputType
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 修改一条流水（金额 / 名称 / 方向 / 分类 / 支付方式 / 备注 + 小票增删）。
 * 流水页和统计页共用；onChanged 在保存、删小票、删除后调用，由调用方刷新自己的界面。
 */
fun flowEditDialog(act: MainActivity, bookId: String, o: JSONObject, onChanged: () -> Unit) {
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
                    onChanged()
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
                            onChanged()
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
                    onChanged()
                } catch (e: Exception) {
                    act.toast(e.message ?: "保存失败")
                }
            }
        }
        .setNeutralButton("删除") { _, _ -> flowConfirmDelete(act, bookId, o, onChanged) }
        .setNegativeButton("取消", null)
        .show()
}

/** 删除一条流水前的确认 */
fun flowConfirmDelete(act: MainActivity, bookId: String, o: JSONObject, onChanged: () -> Unit) {
    AlertDialog.Builder(act)
        .setTitle("删除这条记录？")
        .setMessage((o.optString("name").ifBlank { o.optString("industryType") }) + "  ¥" + money(o.optDouble("money", 0.0)))
        .setPositiveButton("删除") { _, _ ->
            act.lifecycleScope.launch {
                try {
                    Api.deleteFlow(bookId, o.optLong("id"))
                    act.toast("已删除")
                    onChanged()
                } catch (e: Exception) {
                    act.toast(e.message ?: "删除失败")
                }
            }
        }
        .setNegativeButton("取消", null)
        .show()
}
