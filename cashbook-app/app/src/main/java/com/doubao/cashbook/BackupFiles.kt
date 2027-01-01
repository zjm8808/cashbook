package com.doubao.cashbook

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 手机上的备份文件。
 * Android 10 及以上存到公共「Download/记账本备份/」，不用申请存储权限，文件管理器、电脑 USB 都能看到；
 * Android 7~9 存到应用专属目录（公共下载目录那样写需要额外存储权限，这里不折腾）。
 */
object BackupFiles {
    const val DIR = "记账本备份"
    private const val MIME = "application/zip"

    data class Item(val name: String, val size: Long, val time: Long, val uri: Uri?, val file: File?)

    private fun relativePath(): String = Environment.DIRECTORY_DOWNLOADS + "/" + DIR + "/"

    fun defaultName(): String =
        "记账本备份-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA).format(Date()) + ".zip"

    /** 保存备份包，返回给用户看的路径 */
    fun save(ctx: Context, name: String, bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, MIME)
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath())
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("写不进下载目录")
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("写不进下载目录")
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            return "Download/" + DIR + "/" + name
        }
        val dir = legacyDir(ctx).apply { mkdirs() }
        val f = File(dir, name)
        f.writeBytes(bytes)
        return f.absolutePath
    }

    fun list(ctx: Context): List<Item> {
        val out = ArrayList<Item>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val proj = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.DATE_ADDED
            )
            val sel = MediaStore.Downloads.RELATIVE_PATH + "=?"
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj, sel, arrayOf(relativePath()),
                MediaStore.Downloads.DATE_ADDED + " DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    if (!name.endsWith(".zip", true)) continue
                    val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0))
                    out.add(Item(name, c.getLong(2), c.getLong(3) * 1000L, uri, null))
                }
            }
        } else {
            legacyDir(ctx).listFiles()?.sortedByDescending { it.lastModified() }?.forEach { f ->
                if (f.isFile && f.name.endsWith(".zip", true)) {
                    out.add(Item(f.name, f.length(), f.lastModified(), null, f))
                }
            }
        }
        return out
    }

    fun read(ctx: Context, item: Item): ByteArray {
        item.uri?.let { u ->
            ctx.contentResolver.openInputStream(u)?.use { return it.readBytes() }
        }
        item.file?.let { if (it.isFile) return it.readBytes() }
        throw IllegalStateException("读不到这个备份文件，可能已被删除")
    }

    private fun legacyDir(ctx: Context): File =
        File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), DIR)
}
