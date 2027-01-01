package com.doubao.cashbook

import android.content.Context
import java.security.MessageDigest
import java.util.UUID

/**
 * 本机保存的"离线登录凭据"：只存密码的加盐哈希，不存明文。
 * 登录成功一次后写入；之后没网时输入同样的账号密码就能进 App（记的账先存手机，联网再传）。
 */
object OfflineAuth {

    private const val USER = "oa_user"
    private const val SALT = "oa_salt"
    private const val HASH = "oa_hash"

    private fun sp(ctx: Context) = ctx.getSharedPreferences("cashbook", Context.MODE_PRIVATE)

    private fun sha(s: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        bytes.forEach { sb.append(String.format("%02x", it)) }
        return sb.toString()
    }

    fun save(ctx: Context, user: String, pass: String) {
        if (user.isBlank() || pass.isBlank()) return
        val salt = UUID.randomUUID().toString().replace("-", "")
        sp(ctx).edit()
            .putString(USER, user)
            .putString(SALT, salt)
            .putString(HASH, sha(salt + pass))
            .apply()
    }

    fun hasCredential(ctx: Context): Boolean = (sp(ctx).getString(HASH, "") ?: "").isNotEmpty()

    fun lastUser(ctx: Context): String = sp(ctx).getString(USER, "") ?: ""

    fun check(ctx: Context, user: String, pass: String): Boolean {
        val p = sp(ctx)
        val u = p.getString(USER, "") ?: ""
        val salt = p.getString(SALT, "") ?: ""
        val hash = p.getString(HASH, "") ?: ""
        if (hash.isEmpty() || salt.isEmpty() || u.isBlank()) return false
        if (u != user.trim()) return false
        return sha(salt + pass) == hash
    }

    fun clear(ctx: Context) {
        sp(ctx).edit().remove(USER).remove(SALT).remove(HASH).apply()
    }
}
