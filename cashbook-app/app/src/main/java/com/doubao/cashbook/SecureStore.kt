package com.doubao.cashbook

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 本机"记住密码"：用 Android Keystore 里的 AES 密钥加密后存 SharedPreferences（不落明文）。
 * 作用是离线进入 App 后，一恢复网络就能自动重新登录、把离线记的账传上去。
 */
object SecureStore {

    private const val ALIAS = "cashbook_auto_login"
    private const val KEY = "oa_pw"

    private fun sp(ctx: Context) = ctx.getSharedPreferences("cashbook", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        val existing = ks.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    fun savePass(ctx: Context, pass: String): Boolean = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val enc = c.doFinal(pass.toByteArray(Charsets.UTF_8))
        val blob = c.iv + enc
        sp(ctx).edit().putString(KEY, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
        true
    } catch (e: Exception) {
        false
    }

    fun loadPass(ctx: Context): String? {
        return try {
            val raw = sp(ctx).getString(KEY, "") ?: ""
            if (raw.isEmpty()) {
                null
            } else {
                val blob = Base64.decode(raw, Base64.NO_WRAP)
                if (blob.size < 13) {
                    null
                } else {
                    val iv = blob.copyOfRange(0, 12)
                    val data = blob.copyOfRange(12, blob.size)
                    val c = Cipher.getInstance("AES/GCM/NoPadding")
                    c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
                    String(c.doFinal(data), Charsets.UTF_8)
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    fun clear(ctx: Context) {
        sp(ctx).edit().remove(KEY).apply()
    }
}
