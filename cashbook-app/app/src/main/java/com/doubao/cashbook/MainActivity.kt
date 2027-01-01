package com.doubao.cashbook

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File

class MainActivity : AppCompatActivity() {

    lateinit var prefs: Prefs

    private var contentBox: FrameLayout? = null
    private var bottomBar: LinearLayout? = null
    private val tabs = mutableListOf<TextView>()

    private var addPage: AddPage? = null
    private var flowPage: FlowPage? = null
    private var statsPage: StatsPage? = null
    private var mePage: MePage? = null

    private var photoCallback: ((List<ByteArray>) -> Unit)? = null
    private var photoFile: File? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var autoLoginRunning = false

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val cb = photoCallback
        photoCallback = null
        if (!ok) return@registerForActivityResult
        val f = photoFile ?: return@registerForActivityResult
        val bytes = compress(f)
        if (bytes == null) toast("读取照片失败") else cb?.invoke(listOf(bytes))
    }

    private val pickImages = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val cb = photoCallback
        photoCallback = null
        lifecycleScope.launch {
            val list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                uris.mapNotNull { uri -> readImage(uri) }
            }
            if (list.isEmpty()) toast("读取图片失败") else cb?.invoke(list)
        }
    }

    private fun readImage(uri: Uri): ByteArray? = try {
        val dir = File(cacheDir, "camera")
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, "pick_" + System.currentTimeMillis() + "_" + Math.abs(uri.hashCode()) + ".jpg")
        contentResolver.openInputStream(uri)?.use { input ->
            f.outputStream().use { out -> input.copyTo(out) }
        }
        compress(f)
    } catch (e: Exception) {
        null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (prefs.token.isBlank()) showLogin() else enterApp()
    }

    // ---------------- 登录 ----------------

    private fun showLogin() {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(C_BG)
        val box = col()
        box.setPadding(dp(22), dp(60), dp(22), dp(24))

        box.addView(tv("记账本", 26f, C_TEXT, true))
        box.addView(tv("手机端 App · 数据存在你的群晖 Cashbook", 13f, C_SUB).mlp(top = 6, bottom = 18))
        if (OfflineAuth.hasCredential(this)) {
            box.addView(tv("本机已保存离线登录（" + OfflineAuth.lastUser(this) + "）：断网也能进，记的账先存手机", 11.5f, C_PRIMARY)
                .mlp(bottom = 10))
        }

        val baseInput = et("桥接服务地址", android.text.InputType.TYPE_TEXT_VARIATION_URI).also {
            it.setText(prefs.base)
            it.mlp(bottom = 12)
        }
        val userInput = et("Cashbook 用户名").also {
            it.setText(prefs.username)
            it.mlp(bottom = 12)
        }
        val passInput = et("Cashbook 密码", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD).also {
            it.mlp(bottom = 8)
        }
        box.addView(baseInput)
        box.addView(userInput)
        box.addView(passInput)
        box.addView(tv("桥接服务地址：默认 http://kx8808.asia:8092，局域网可改 http://192.168.31.173:8092", 11.5f, C_SUB)
            .mlp(bottom = 6))
        box.addView(tv("没网也能进：以前登录成功过，用同一个账号密码即可离线进入，记的账先存手机，联网自动上传。", 11.5f, C_SUB)
            .mlp(bottom = 18))

        val btn = tv("登录", 16f, 0xFFFFFFFF.toInt(), true)
        btn.gravity = Gravity.CENTER
        btn.background = round(C_PRIMARY, 12)
        btn.setPadding(0, dp(13), 0, dp(13))
        btn.mlp(top = 6)
        box.addView(btn)

        btn.setOnClickListener {
            val url = baseInput.text.toString().trim()
            val u = userInput.text.toString().trim()
            val p = passInput.text.toString()
            if (url.isBlank() || u.isBlank() || p.isBlank()) {
                toast("请填完整")
                return@setOnClickListener
            }
            btn.text = "登录中…"
            btn.isEnabled = false
            lifecycleScope.launch {
                try {
                    Api.login(url, u, p)
                    prefs.base = url
                    prefs.token = Api.token
                    prefs.username = u
                    OfflineAuth.save(this@MainActivity, u, p)
                    SecureStore.savePass(this@MainActivity, p)
                    enterApp()
                } catch (e: OfflineException) {
                    // 没网：本机有上次的登录记录就放行，先记在手机里
                    if (OfflineAuth.check(this@MainActivity, u, p)) {
                        prefs.base = url
                        prefs.username = u
                        Api.base = url
                        Api.token = prefs.token
                        SecureStore.savePass(this@MainActivity, p)
                        toast("现在没网，已离线进入：联网后会自动登录并上传")
                        enterApp()
                    } else {
                        toast(
                            if (OfflineAuth.hasCredential(this@MainActivity))
                                "现在没网，密码和上次登录时的不一致"
                            else "现在没网，本机还没有离线登录记录，请联网登录一次"
                        )
                        btn.text = "登录"
                        btn.isEnabled = true
                    }
                } catch (e: Exception) {
                    toast(e.message ?: "登录失败")
                    btn.text = "登录"
                    btn.isEnabled = true
                }
            }
        }

        scroll.addView(box)
        setContentView(scroll)
        Updater.checkAndOffer(this, silent = true)
    }

    // ---------------- 主界面 ----------------

    fun enterApp() {
        Api.base = prefs.base
        Api.token = prefs.token
        Api.onAuthExpired = {
            // token 被服务端拒绝时只提醒，不自动退出：断网/网络抖动时清登录态会把用户锁在外面
            toast("登录已过期，可在「我的 → 退出登录」后用密码重新登录一次")
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C_BG)

        contentBox = FrameLayout(this)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(contentBox, lp)

        bottomBar = LinearLayout(this)
        bottomBar!!.orientation = LinearLayout.HORIZONTAL
        bottomBar!!.setBackgroundColor(C_CARD)
        bottomBar!!.setPadding(0, dp(6), 0, dp(6))
        root.addView(
            bottomBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val names = listOf("＋ 记账", "流水", "统计", "我的")
        tabs.clear()
        names.forEachIndexed { i, name ->
            val t = tv(name, 12.5f, C_SUB, false)
            t.gravity = Gravity.CENTER
            t.setPadding(0, dp(8), 0, dp(8))
            t.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            t.setOnClickListener { switchTab(i) }
            bottomBar!!.addView(t)
            tabs.add(t)
        }

        setContentView(root)
        switchTab(0)
        Updater.checkAndOffer(this, silent = true)
        watchNetwork()
        lifecycleScope.launch {
            kotlinx.coroutines.delay(800)
            ensureOnline { autoSyncOffline() }
        }
    }

    // ---------------- 恢复联网后自动登录 ----------------

    /**
     * token 为空（离线进入）时，一有网就用本机记住的账号密码自动登录，成功后回主界面继续。
     * ok=true 表示已在线（本来就登录着，或刚自动登录成功）。
     */
    fun ensureOnline(onDone: ((Boolean) -> Unit)? = null) {
        if (Api.token.isNotBlank()) {
            onDone?.invoke(true)
            return
        }
        if (autoLoginRunning) {
            onDone?.invoke(false)
            return
        }
        val user = OfflineAuth.lastUser(this)
        val pass = SecureStore.loadPass(this)
        if (user.isBlank() || pass.isNullOrBlank()) {
            onDone?.invoke(false)
            return
        }
        if (!OfflineSync.hasNetwork(this)) {
            onDone?.invoke(false)
            return
        }
        autoLoginRunning = true
        lifecycleScope.launch {
            var ok = false
            try {
                Api.login(prefs.base, user, pass)
                prefs.token = Api.token
                prefs.username = user
                ok = true
                toast("已恢复联网，自动登录成功")
                addPage?.refreshAfterSync()
                mePage?.refreshPending()
            } catch (e: Exception) {
                toast("自动登录没成功：" + (e.message ?: "") + "，可在「我的」里点『去登录』")
            } finally {
                autoLoginRunning = false
            }
            onDone?.invoke(ok)
        }
    }

    // ---------------- 离线记账自动补传 ----------------

    /** 网络恢复（重新联网/切回 WiFi）时自动把手机里暂存的记账传上去 */
    private fun watchNetwork() {
        if (netCallback != null) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runOnUiThread {
                        lifecycleScope.launch {
                            kotlinx.coroutines.delay(600)
                            // 先尝试把离线模式的登录补上，再补传离线记账
                            ensureOnline { autoSyncOffline() }
                        }
                    }
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            netCallback = cb
        } catch (e: Exception) {
            netCallback = null
        }
    }

    fun autoSyncOffline(onDone: (() -> Unit)? = null) {
        if (prefs.token.isBlank()) {
            onDone?.invoke()
            return
        }
        if (OfflineSync.pendingCount(this) == 0) {
            addPage?.refreshPending()
            mePage?.refreshPending()
            onDone?.invoke()
            return
        }
        lifecycleScope.launch {
            val r = OfflineSync.syncAll(this@MainActivity)
            val ok = r.first
            val left = r.second
            if (ok > 0) {
                val tail = if (left > 0) "，还有 " + left + " 条没传" else ""
                toast("已自动上传 " + ok + " 条离线记账" + tail)
                addPage?.refreshAfterSync()
                flowPage?.onShow()
            }
            addPage?.refreshPending()
            mePage?.refreshPending()
            onDone?.invoke()
        }
    }

    override fun onDestroy() {
        netCallback?.let {
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(it)
            } catch (e: Exception) {
            }
        }
        netCallback = null
        super.onDestroy()
    }

    fun switchTab(index: Int) {
        tabs.forEachIndexed { i, t ->
            val on = i == index
            t.setTextColor(if (on) C_PRIMARY else C_SUB)
            t.typeface = if (on) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
        val view = when (index) {
            0 -> {
                if (addPage == null) addPage = AddPage(this)
                addPage!!.onShow()
                addPage!!.root
            }
            1 -> {
                if (flowPage == null) flowPage = FlowPage(this)
                flowPage!!.onShow()
                flowPage!!.root
            }
            2 -> {
                if (statsPage == null) statsPage = StatsPage(this)
                statsPage!!.onShow()
                statsPage!!.root
            }
            else -> {
                if (mePage == null) mePage = MePage(this)
                mePage!!.onShow()
                mePage!!.root
            }
        }
        contentBox?.removeAllViews()
        contentBox?.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun goTab(index: Int) = switchTab(index)

    fun logout() {
        prefs.clearLogin()
        Api.token = ""
        addPage = null
        flowPage = null
        statsPage = null
        mePage = null
        showLogin()
    }

    // ---------------- 工具 ----------------

    fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    fun takePhoto(cb: (List<ByteArray>) -> Unit) {
        photoCallback = cb
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("添加小票（可多张）")
            .setItems(arrayOf("拍照", "从相册选（可多张）")) { _, which ->
                if (which == 0) openCamera() else pickImages.launch("image/*")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openCamera() {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        if (intent.resolveActivity(packageManager) == null) {
            toast("没找到相机应用，改从相册选")
            pickImages.launch("image/*")
            return
        }
        try {
            val dir = File(cacheDir, "camera")
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, "receipt_" + System.currentTimeMillis() + ".jpg")
            photoFile = f
            val uri = FileProvider.getUriForFile(this, "com.doubao.cashbook.fileprovider", f)
            takePicture.launch(uri)
        } catch (e: Exception) {
            toast("无法打开相机：" + (e.message ?: "") + "，可改从相册选")
            pickImages.launch("image/*")
        }
    }

    private fun compress(file: File): ByteArray? {
        if (!file.exists()) return null
        return try {
            val opts = BitmapFactory.Options()
            opts.inJustDecodeBounds = true
            BitmapFactory.decodeFile(file.absolutePath, opts)
            var scale = 1
            while (opts.outWidth / scale > 1440 || opts.outHeight / scale > 1440) scale *= 2
            val opts2 = BitmapFactory.Options()
            opts2.inSampleSize = scale
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts2) ?: return null
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            bmp.recycle()
            out.toByteArray()
        } catch (e: Exception) {
            null
        }
    }
}
