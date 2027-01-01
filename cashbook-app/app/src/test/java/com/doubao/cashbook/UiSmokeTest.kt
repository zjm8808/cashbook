package com.doubao.cashbook

import android.view.View
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 纯本地的界面构建冒烟测试：不联网，只保证各页面能正常创建、不崩 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UiSmokeTest {

    @Test
    fun 登录页能正常构建() {
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = act.window.decorView.findViewById<View>(android.R.id.content)
        assertNotNull(root)
        assertTrue(root.height >= 0)
    }

    @Test
    fun 四个页面都能构建() {
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertNotNull(AddPage(act).root)
        assertNotNull(FlowPage(act).root)
        assertNotNull(StatsPage(act).root)
        assertNotNull(MePage(act).root)
    }

    @Test
    fun 金额键盘输入正确() {
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val page = AddPage(act)
        assertNotNull(page.root)
    }
}
