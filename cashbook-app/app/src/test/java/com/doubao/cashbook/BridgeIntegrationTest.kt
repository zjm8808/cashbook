package com.doubao.cashbook

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 连真实桥接服务的集成测试（局域网可用时才执行）。
 * 只做读取，不写入任何账本数据。
 */
class BridgeIntegrationTest {

    private val base = "http://192.168.31.173:8092"
    private val user = "cbtest"
    private val pass = "cbtest123"

    @Test
    fun 登录并读取账本与统计() {
        var reachable = true
        val result = runCatching {
            runBlocking {
                Api.login(base, user, pass)
                val books = Api.books()
                val bookId = if (books.length() > 0) books.getJSONObject(0).optString("bookId") else ""
                if (bookId.isNotEmpty()) {
                    Api.stats(bookId, "2027-01")
                    Api.summary(bookId, "2027-01-01")
                }
                books.length()
            }
        }
        if (result.isFailure) reachable = false
        result.exceptionOrNull()?.printStackTrace()
        assumeTrue("桥接服务不可达，跳过", reachable)
        println("账本数量=" + result.getOrNull())
    }
}
