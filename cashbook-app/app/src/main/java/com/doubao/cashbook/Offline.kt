package com.doubao.cashbook

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** 一条离线暂存的记账（网络恢复后自动补传到 Cashbook） */
data class PendingFlow(
    val id: String,
    val payload: JSONObject,
    val bookId: String,
    val bookName: String,
    val photos: List<File>,
    val createdAt: Long
)

object PendingStore {

    private fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, "pending")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun loadAll(ctx: Context): List<PendingFlow> {
        val d = dir(ctx)
        val files = d.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return ArrayList()
        val out = ArrayList<PendingFlow>()
        for (f in files) {
            try {
                val meta = JSONObject(f.readText())
                val id = meta.optString("id")
                val payload = meta.optJSONObject("payload") ?: continue
                val names = meta.optJSONArray("photos") ?: JSONArray()
                val photos = ArrayList<File>()
                for (i in 0 until names.length()) {
                    val pf = File(d, names.optString(i))
                    if (pf.exists()) photos.add(pf)
                }
                out.add(
                    PendingFlow(
                        id, payload, meta.optString("bookId"), meta.optString("bookName"),
                        photos, meta.optLong("createdAt")
                    )
                )
            } catch (e: Exception) {
                // 坏文件跳过，不影响其它条目
            }
        }
        out.sortBy { it.createdAt }
        return out
    }

    fun count(ctx: Context): Int = loadAll(ctx).size

    fun save(ctx: Context, payload: JSONObject, bookId: String, bookName: String, photos: List<ByteArray>): PendingFlow {
        val id = UUID.randomUUID().toString().replace("-", "").take(16)
        val d = dir(ctx)
        val names = JSONArray()
        val saved = ArrayList<File>()
        photos.forEachIndexed { i, bytes ->
            val f = File(d, id + "-" + i + ".jpg")
            try {
                f.writeBytes(bytes)
                names.put(f.name)
                saved.add(f)
            } catch (e: Exception) {
                // 单张写不进去就丢掉这张，流水本身仍保存
            }
        }
        val meta = JSONObject()
            .put("id", id)
            .put("bookId", bookId)
            .put("bookName", bookName)
            .put("createdAt", System.currentTimeMillis())
            .put("payload", payload)
            .put("photos", names)
        File(d, id + ".json").writeText(meta.toString())
        return PendingFlow(id, payload, bookId, bookName, saved, System.currentTimeMillis())
    }

    fun remove(ctx: Context, p: PendingFlow) {
        val d = dir(ctx)
        try {
            File(d, p.id + ".json").delete()
        } catch (e: Exception) {
        }
        p.photos.forEach { f -> try { f.delete() } catch (e: Exception) {} }
    }

    fun clear(ctx: Context) {
        val d = dir(ctx)
        d.listFiles()?.forEach { f -> try { f.delete() } catch (e: Exception) {} }
    }
}

object OfflineSync {

    @Volatile
    private var running = false

    /** 系统层面的联网判断（是否有可用网络）；真正能不能连上桥接，靠请求结果判断 */
    fun hasNetwork(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val n: Network? = cm.activeNetwork
            val c = if (n == null) null else cm.getNetworkCapabilities(n)
            c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: Exception) {
            true
        }
    }

    fun pendingCount(ctx: Context): Int = PendingStore.count(ctx)

    /**
     * 把手机里暂存的记账逐条补传。
     * 返回 Triple(本次成功条数, 剩余条数, 提示语)
     */
    suspend fun syncAll(ctx: Context): Triple<Int, Int, String> = withContext(Dispatchers.IO) {
        if (running) return@withContext Triple(0, PendingStore.count(ctx), "正在同步")
        if (Api.token.isBlank()) return@withContext Triple(0, PendingStore.count(ctx), "未登录")
        running = true
        var ok = 0
        var note = ""
        try {
            for (p in PendingStore.loadAll(ctx)) {
                try {
                    val created = Api.addFlow(p.payload)
                    val fid = created.optLong("id")
                    if (fid > 0 && p.photos.isNotEmpty()) {
                        val files = p.photos.mapIndexed { i, f ->
                            Pair("receipt_" + fid + "_" + (i + 1) + ".jpg", f.readBytes())
                        }
                        Api.uploadInvoice(p.bookId, fid, files, "image/jpeg")
                    }
                    PendingStore.remove(ctx, p)
                    ok++
                } catch (e: IOException) {
                    // 网络问题：停止本次同步，剩下的下次再来
                    note = "网络不通"
                    break
                } catch (e: Exception) {
                    // 业务错误（比如数据有问题）：这条留着，继续试后面的
                    note = e.message ?: "上传失败"
                }
            }
        } finally {
            running = false
        }
        Triple(ok, PendingStore.count(ctx), note)
    }
}
