package com.doubao.cashbook

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("cashbook", Context.MODE_PRIVATE)

    var base: String
        get() = sp.getString("base", "http://kx8808.asia:8092") ?: ""
        set(v) = sp.edit().putString("base", v).apply()

    var token: String
        get() = sp.getString("token", "") ?: ""
        set(v) = sp.edit().putString("token", v).apply()

    var username: String
        get() = sp.getString("username", "") ?: ""
        set(v) = sp.edit().putString("username", v).apply()

    var bookId: String
        get() = sp.getString("bookId", "") ?: ""
        set(v) = sp.edit().putString("bookId", v).apply()

    var bookName: String
        get() = sp.getString("bookName", "") ?: ""
        set(v) = sp.edit().putString("bookName", v).apply()

    /** 上次备份完成的时间（毫秒），0 表示还没备份过 */
    var lastBackup: Long
        get() = sp.getLong("lastBackup", 0L)
        set(v) = sp.edit().putLong("lastBackup", v).apply()

    /** 分类/支付方式的缓存（离线时也能选），按账本存最近一次的接口结果 */
    fun typesCache(bookId: String): String = sp.getString("tc_" + bookId, "") ?: ""

    fun putTypesCache(bookId: String, json: String) {
        sp.edit().putString("tc_" + bookId, json).apply()
    }

    fun clearLogin() {
        sp.edit().putString("token", "").apply()
    }

    /**
     * 分类/支付方式的自定义与隐藏列表（按账本 + 类别分开存）。
     * 名字里可能有特殊字符，用 \u0001 分隔。
     */
    fun list(key: String): MutableList<String> {
        val raw = sp.getString("t_" + key, "") ?: ""
        val out = ArrayList<String>()
        if (raw.isNotBlank()) raw.split('\u0001').forEach { if (it.isNotBlank()) out.add(it) }
        return out
    }

    fun put(key: String, values: List<String>) {
        sp.edit().putString("t_" + key, values.joinToString("\u0001")).apply()
    }

    fun remember(key: String, name: String) {
        val l = list(key)
        if (!l.contains(name)) {
            l.add(name)
            put(key, l)
        }
    }

    fun forget(key: String, name: String) {
        val l = list(key)
        if (l.remove(name)) put(key, l)
    }
}
