package com.doubao.cashbook

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * App 自更新：版本信息来自桥接服务 /api/app/version（群晖上 releases/latest.json），
 * 安装包由桥接服务 /apk/<文件名> 直接提供，不走外网第三方。
 */
object Updater {

    data class Info(
        val versionCode: Int,
        val versionName: String,
        val url: String,
        val size: Long,
        val notes: String,
        val md5: String
    )

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    private fun sizeText(b: Long): String = when {
        b <= 0 -> "未知大小"
        b > 1024 * 1024 -> String.format("%.1f MB", b / 1024.0 / 1024.0)
        else -> String.format("%.0f KB", b / 1024.0)
    }

    suspend fun check(base: String): Info? = withContext(Dispatchers.IO) {
        try {
            val url = base.trim().trimEnd('/') + "/api/app/version"
            client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@withContext null
                val o = try {
                    JSONObject(text)
                } catch (e: Exception) {
                    return@withContext null
                }
                if (o.optInt("c", -1) != 200) return@withContext null
                val d = o.optJSONObject("d") ?: return@withContext null
                Info(
                    d.optInt("versionCode", 0),
                    d.optString("versionName"),
                    d.optString("url"),
                    d.optLong("size", 0),
                    d.optString("notes"),
                    d.optString("md5")
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 检查更新；有新版就弹窗。silent=true 时无新版不提示。 */
    fun checkAndOffer(act: MainActivity, silent: Boolean) {
        act.lifecycleScope.launch {
            val info = check(act.prefs.base) ?: run {
                if (!silent) act.toast("连不上桥接服务，检查网络或地址")
                return@launch
            }
            if (info.versionCode <= BuildConfig.VERSION_CODE) {
                if (!silent) act.toast("已是最新版 v" + BuildConfig.VERSION_NAME)
                return@launch
            }
            val msg = buildString {
                append("当前版本 v").append(BuildConfig.VERSION_NAME)
                append("\n新版本 v").append(info.versionName)
                append("（").append(sizeText(info.size)).append("）")
                if (info.notes.isNotBlank()) append("\n\n").append(info.notes)
            }
            AlertDialog.Builder(act)
                .setTitle("发现新版本")
                .setMessage(msg)
                .setPositiveButton("立即更新") { _, _ -> download(act, info) }
                .setNegativeButton("以后再说", null)
                .show()
        }
    }

    private fun download(act: MainActivity, info: Updater.Info) {
        if (info.url.isBlank()) {
            act.toast("安装包地址无效")
            return
        }
        val dir = File(act.cacheDir, "update").apply { if (!exists()) mkdirs() }
        val apk = File(dir, "cashbook-" + info.versionName + ".apk")
        // 上次已经下好的包直接用，省一次 5MB 下载
        if (apk.exists() && info.size > 0 && apk.length() == info.size) {
            install(act, apk)
            return
        }

        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 100
        bar.progress = 0
        val label = TextView(act).apply {
            text = "0%"
            setPadding(act.dp(20), act.dp(14), act.dp(20), 0)
        }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(bar, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(act.dp(20), act.dp(18), act.dp(20), 0) })
            addView(label)
        }
        var cancelled = false
        val dialog = AlertDialog.Builder(act)
            .setTitle("正在下载 v" + info.versionName)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("取消") { _, _ -> cancelled = true }
            .create()
        dialog.show()

        act.lifecycleScope.launch {
            val okFile = withContext(Dispatchers.IO) {
                try {
                    val req = Request.Builder().url(info.url).get().build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@withContext null
                        val total = resp.body?.contentLength() ?: -1L
                        resp.body?.byteStream()?.use { input ->
                            apk.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                var done = 0L
                                var last = 0
                                while (true) {
                                    if (cancelled) return@withContext null
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    val pct = if (total > 0) ((done * 100) / total).toInt() else -1
                                    val show = if (pct >= 0) pct else ((done / 1024) % 100).toInt()
                                    if (show != last) {
                                        last = show
                                        withContext(Dispatchers.Main) {
                                            bar.progress = if (pct >= 0) pct else 0
                                            label.text = if (pct >= 0) "$pct%  ${sizeText(done)} / ${sizeText(total)}"
                                            else "已下载 ${sizeText(done)}"
                                        }
                                    }
                                }
                            }
                        }
                    }
                    apk
                } catch (e: Exception) {
                    null
                }
            }
            if (dialog.isShowing) dialog.dismiss()
            if (okFile == null || !okFile.exists() || okFile.length() < 1024) {
                Toast.makeText(act, "下载失败，请重试", Toast.LENGTH_SHORT).show()
                return@launch
            }
            install(act, okFile)
        }
    }

    fun install(act: MainActivity, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !act.packageManager.canRequestPackageInstalls()
        ) {
            AlertDialog.Builder(act)
                .setTitle("需要允许安装应用")
                .setMessage("系统还没给「记账本」安装应用的权限，去设置里打开「允许来自此来源的应用」后回来再点一次更新。")
                .setPositiveButton("去设置") { _, _ ->
                    try {
                        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName))
                        act.startActivity(i)
                    } catch (e: Exception) {
                        try {
                            act.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        } catch (e2: Exception) {
                            act.toast("请手动到系统设置里允许安装")
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(act, act.packageName + ".fileprovider", apk)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            act.startActivity(i)
        } catch (e: Exception) {
            act.toast("无法调起安装器：" + (e.message ?: ""))
        }
    }
}
