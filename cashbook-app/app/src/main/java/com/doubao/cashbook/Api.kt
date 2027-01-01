package com.doubao.cashbook

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ApiException(message: String) : Exception(message)

/** 连不上桥接（没网 / 服务器不通）。调用方看到它就明白该"先存手机、联网再传" */
class OfflineException : java.io.IOException("现在没网，操作先记在手机里")

/**
 * 所有请求都发往群晖上的桥接服务（cashbook-bridge），由它转给 Cashbook。
 * 登录用的是 Cashbook 自己的账号密码，token 也是 Cashbook 签发的 JWT。
 */
object Api {
    var base: String = ""
    var token: String = ""

    /** token 过期（服务端返 401）时回调，界面据此回到登录页 */
    var onAuthExpired: (() -> Unit)? = null

    private val JSON = "application/json; charset=utf-8".toMediaTypeOrNull()

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .writeTimeout(40, TimeUnit.SECONDS)
        .build()

    /** 备份/恢复可能几十秒到几分钟，单独给长超时 */
    private val slowClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(10, TimeUnit.MINUTES)
        .build()

    private suspend fun call(method: String, path: String, body: JSONObject? = null): Any? =
        withContext(Dispatchers.IO) {
            // 离线进入（还没登录）时不要发请求，直接当"没网"处理，记账照旧进本地队列
            if (token.isEmpty() && path != "/api/login" && !path.startsWith("/api/ping")) {
                throw OfflineException()
            }
            val url = base.trim().trimEnd('/') + path
            val rb = Request.Builder().url(url)
            if (token.isNotEmpty()) rb.header("Authorization", token)
            if (method == "POST") {
                rb.post((body?.toString() ?: "{}").toRequestBody(JSON))
            } else {
                rb.get()
            }
            try {
                client.newCall(rb.build()).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        if (resp.code == 401) {
                            val cb = onAuthExpired
                            if (cb != null) {
                                android.os.Handler(android.os.Looper.getMainLooper()).post { cb() }
                            }
                            throw ApiException("登录已过期，请重新登录一次")
                        }
                        throw ApiException("网络异常 HTTP ${resp.code}")
                    }
                    val obj = try {
                        JSONObject(text)
                    } catch (e: Exception) {
                        throw ApiException("服务返回格式异常")
                    }
                    if (obj.optInt("c", -1) != 200) {
                        throw ApiException(obj.optString("m").ifBlank { "操作失败" })
                    }
                    obj.opt("d")
                }
            } catch (e: java.io.IOException) {
                if (e is OfflineException) throw e
                throw OfflineException()
            }
        }

    suspend fun login(baseUrl: String, username: String, password: String): JSONObject {
        base = baseUrl.trim().trimEnd('/')
        token = ""
        val d = call("POST", "/api/login", JSONObject().put("username", username).put("password", password))
        val obj = d as? JSONObject ?: throw ApiException("登录失败")
        token = obj.optString("token")
        if (token.isEmpty()) throw ApiException("登录失败")
        return obj
    }

    suspend fun ping(baseUrl: String): JSONObject {
        val old = base
        base = baseUrl
        try {
            return call("GET", "/api/ping") as? JSONObject ?: JSONObject()
        } finally {
            base = old
        }
    }

    suspend fun books(): JSONArray = (call("GET", "/api/books") as? JSONArray) ?: JSONArray()

    suspend fun addBook(name: String): JSONObject =
        call("POST", "/api/books/add", JSONObject().put("bookName", name)) as JSONObject

    suspend fun types(bookId: String): JSONObject =
        (call("GET", "/api/types?bookId=" + enc(bookId)) as? JSONObject) ?: JSONObject()

    suspend fun addFlow(payload: JSONObject): JSONObject =
        call("POST", "/api/flows", payload) as JSONObject

    suspend fun updateFlow(payload: JSONObject): JSONObject =
        call("POST", "/api/flows/update", payload) as JSONObject

    suspend fun deleteFlow(bookId: String, id: Long) {
        call("POST", "/api/flows/delete", JSONObject().put("bookId", bookId).put("id", id))
    }

    suspend fun flows(bookId: String, startDay: String? = null, endDay: String? = null, pageSize: Int = -1): JSONObject {
        val body = JSONObject().put("bookId", bookId).put("pageNum", 1).put("pageSize", pageSize)
        if (startDay != null) body.put("startDay", startDay)
        if (endDay != null) body.put("endDay", endDay)
        return (call("POST", "/api/flows/page", body) as? JSONObject) ?: JSONObject()
    }

    suspend fun summary(bookId: String, day: String): JSONObject =
        (call("GET", "/api/summary?bookId=" + enc(bookId) + "&day=" + enc(day)) as? JSONObject) ?: JSONObject()

    suspend fun calendar(bookId: String, month: String): JSONObject =
        (call("GET", "/api/calendar?bookId=" + enc(bookId) + "&month=" + enc(month)) as? JSONObject) ?: JSONObject()

    suspend fun stats(bookId: String, month: String): JSONObject =
        (call("GET", "/api/stats?bookId=" + enc(bookId) + "&month=" + enc(month)) as? JSONObject) ?: JSONObject()

    suspend fun mergeAuto(bookId: String): JSONArray =
        (call("POST", "/api/merge/auto", JSONObject().put("bookId", bookId)) as? JSONArray) ?: JSONArray()

    suspend fun mergeConfirm(bookId: String, outId: Long, inId: Long) {
        call(
            "POST", "/api/merge/confirm",
            JSONObject().put("bookId", bookId).put("outId", outId).put("inIds", JSONArray().put(inId))
        )
    }

    /** 批量改名/合并分类与支付方式：把账本里 oldValue 的记录改成 value，返回改动条数 */
    suspend fun updateType(bookId: String, type: String, oldValue: String, value: String): Int {
        val d = call(
            "POST", "/api/types/update",
            JSONObject().put("bookId", bookId).put("type", type).put("oldValue", oldValue).put("value", value)
        )
        return (d as? JSONObject)?.optInt("count") ?: 0
    }

    suspend fun deleteInvoice(bookId: String, flowId: Long, invoice: String) {
        call(
            "POST", "/api/flows/invoice/delete",
            JSONObject().put("bookId", bookId).put("id", flowId).put("invoice", invoice)
        )
    }

    suspend fun uploadInvoice(bookId: String, flowId: Long, files: List<Pair<String, ByteArray>>, mime: String) {
        withContext(Dispatchers.IO) {
            val builder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("bookId", bookId)
                .addFormDataPart("id", flowId.toString())
            files.forEach { f ->
                builder.addFormDataPart("invoice", f.first, f.second.toRequestBody(mime.toMediaTypeOrNull()))
            }
            val body = builder.build()
            val req = Request.Builder()
                .url(base.trim().trimEnd('/') + "/api/flows/invoice")
                .header("Authorization", token)
                .post(body)
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    val obj = try {
                        JSONObject(text)
                    } catch (e: Exception) {
                        throw ApiException("小票上传失败")
                    }
                    if (obj.optInt("c", -1) != 200) {
                        throw ApiException(obj.optString("m").ifBlank { "小票上传失败" })
                    }
                }
            } catch (e: java.io.IOException) {
                if (e is OfflineException) throw e
                throw OfflineException()
            }
        }
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    // ---------- 备份 / 恢复 ----------

    /** 从桥接下载备份包（zip：backup.json + 小票图片） */
    suspend fun backupZip(bookId: String?, withInvoice: Boolean = true): ByteArray =
        withContext(Dispatchers.IO) {
            val q = "/api/backup?bookId=" + enc(bookId?.ifBlank { "all" } ?: "all") +
                "&withInvoice=" + (if (withInvoice) "1" else "0")
            val req = Request.Builder()
                .url(base.trim().trimEnd('/') + q)
                .header("Authorization", token)
                .get()
                .build()
            slowClient.newCall(req).execute().use { resp ->
                val body = resp.body
                if (!resp.isSuccessful || body == null) throw ApiException("备份失败 HTTP ${resp.code}")
                body.bytes()
            }
        }

    /** 服务器上保留的历史备份列表 */
    suspend fun serverBackups(): JSONArray {
        val d = call("GET", "/api/backups") as? JSONObject ?: JSONObject()
        return d.optJSONArray("items") ?: JSONArray()
    }

    suspend fun downloadBackup(file: String): ByteArray = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(base.trim().trimEnd('/') + "/api/backups/" + enc(file))
            .header("Authorization", token)
            .get()
            .build()
        slowClient.newCall(req).execute().use { resp ->
            val body = resp.body
            if (!resp.isSuccessful || body == null) throw ApiException("下载备份失败 HTTP ${resp.code}")
            body.bytes()
        }
    }

    /** 把备份包恢复到指定账本（只新增、不删除、跳过重复） */
    suspend fun restoreZip(bookId: String, blob: ByteArray, skipDuplicate: Boolean = true): JSONObject =
        withContext(Dispatchers.IO) {
            val url = base.trim().trimEnd('/') + "/api/restore?bookId=" + enc(bookId) +
                "&skipDuplicate=" + (if (skipDuplicate) "1" else "0")
            val req = Request.Builder()
                .url(url)
                .header("Authorization", token)
                .post(blob.toRequestBody("application/zip".toMediaTypeOrNull()))
                .build()
            slowClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw ApiException("恢复失败 HTTP ${resp.code}")
                val obj = try {
                    JSONObject(text)
                } catch (e: Exception) {
                    throw ApiException("服务返回格式异常")
                }
                if (obj.optInt("c", -1) != 200) throw ApiException(obj.optString("m").ifBlank { "恢复失败" })
                obj.optJSONObject("d") ?: JSONObject()
            }
        }
}
