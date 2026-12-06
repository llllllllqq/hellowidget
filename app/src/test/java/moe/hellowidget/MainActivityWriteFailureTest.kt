package moe.hellowidget

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.fakes.RoboMenuItem
import org.robolectric.shadows.ShadowToast

/**
 * v8.4.0（审计 P0-3）：**返回键写盘失败时不能把编辑页销毁**。
 *
 * 旧行为：无论写盘成败都 `finish()` —— 磁盘写满这类失败会把用户正在编辑的内容
 * 随 Activity 一起丢掉。新行为：失败时留在编辑页（提示已弹），用户可以再次按返回重试。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class MainActivityWriteFailureTest {

    @After
    fun tearDown() {
        ContentStore.readOverride = null
        ContentStore.writeOverride = null
    }

    @Test
    fun backPressWriteFailure_keepsTheEditorOpenWithItsContent() {
        assertTrue("前置条件：磁盘可写", runBlocking { ContentStore.write("旧内容") })

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        awaitEditorEnabled(activity)
        editorOf(activity).setText("即将写入失败的新内容")

        // 让所有写盘都失败
        ContentStore.writeOverride = { false }

        activity.onBackPressedDispatcher.onBackPressed()
        // 等失败回调在主线程收尾（会弹「保存失败」，并且不再 finish）
        awaitMainIdle { ShadowToast.getTextOfLatestToast() != null }

        assertFalse("写盘失败时不得销毁编辑页（否则内容随 Activity 一起丢失）", activity.isFinishing)
        assertEquals(
            "内容必须还在编辑器里，让用户能重试或自行复制",
            "即将写入失败的新内容",
            editorOf(activity).text.toString()
        )
        assertEquals(
            "必须提示保存失败",
            activity.getString(R.string.save_failed),
            ShadowToast.getTextOfLatestToast()
        )
        assertEquals("磁盘上的旧内容不能被破坏", "旧内容", runBlocking { ContentStore.read() })
    }

    @Test
    fun settingsEntryWriteFailure_staysOnTheEditorAndShowsTheFailure() {
        assertTrue("前置条件：磁盘可写", runBlocking { ContentStore.write("旧内容") })

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        awaitEditorEnabled(activity)
        editorOf(activity).setText("写失败时不能把内容带进设置页")

        ContentStore.writeOverride = { false }
        assertTrue(
            "菜单事件必须被消费",
            activity.onOptionsItemSelected(RoboMenuItem(R.id.action_appearance))
        )
        awaitMainIdle { ShadowToast.getTextOfLatestToast() != null }

        assertNull("写盘失败时不得打开设置页", shadowOf(activity).nextStartedActivity)
        assertFalse("写盘失败时不得销毁编辑页", activity.isFinishing)
        assertEquals(
            "未保存的内容必须还在编辑器里",
            "写失败时不能把内容带进设置页",
            editorOf(activity).text.toString()
        )
        assertEquals(
            "必须提示保存失败",
            activity.getString(R.string.save_failed),
            ShadowToast.getTextOfLatestToast()
        )
        assertEquals("磁盘上的旧内容不能被破坏", "旧内容", runBlocking { ContentStore.read() })
    }

    /**
     * 2026-12-06 审计 C-02 的残余：保存是异步的，期间用户按 Home 后，失败 Toast
     * 不能在后台补弹。内容仍在编辑器里；下次回到前台再保存会重试。
     */
    @Test
    fun writeFailure_afterTheAppGoesToBackground_doesNotShowABackgroundToast() {
        assertTrue("前置条件：磁盘可写", runBlocking { ContentStore.write("旧内容") })

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        awaitEditorEnabled(activity)
        editorOf(activity).setText("保存期间按 Home")

        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        ContentStore.writeOverride = {
            started.complete(Unit)
            release.await()
            false
        }

        assertTrue(
            "菜单事件必须被消费",
            activity.onOptionsItemSelected(RoboMenuItem(R.id.action_appearance))
        )
        runBlocking { withTimeout(5_000) { started.await() } }

        // 写盘还没回来，用户先按了 Home：Activity 进入 STOPPED，Lifecycle 不再是 STARTED
        controller.pause().stop()
        release.complete(Unit)

        awaitMainIdle {
            // 失败回调把 openingSettings 放回 false；它发生在 Toast 判定之后
            !openingSettings(activity)
        }

        assertNull(
            "页面已经不在前台，不能再弹「保存失败」Toast",
            ShadowToast.getTextOfLatestToast()
        )
        assertFalse("写盘失败不得销毁编辑页", activity.isFinishing)
        assertNull("写盘失败时不得打开设置页", shadowOf(activity).nextStartedActivity)
        assertEquals(
            "未保存的内容必须还在编辑器里",
            "保存期间按 Home",
            editorOf(activity).text.toString()
        )
        assertEquals("磁盘上的旧内容不能被破坏", "旧内容", runBlocking { ContentStore.read() })
    }

    /** 读私有的「正在打开设置页」标志：只用于确认失败回调已经收尾，避免负向断言假通过。 */
    private fun openingSettings(activity: MainActivity): Boolean =
        MainActivity::class.java.getDeclaredField("openingSettings")
            .apply { isAccessible = true }
            .getBoolean(activity)

    @Test
    fun backPressAfterARecoveredWrite_finishesNormally() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        awaitEditorEnabled(activity)
        editorOf(activity).setText("正常保存")

        // 第一次失败：留在编辑页
        ContentStore.writeOverride = { false }
        activity.onBackPressedDispatcher.onBackPressed()
        awaitMainIdle { ShadowToast.getTextOfLatestToast() != null }
        assertFalse(activity.isFinishing)

        // 恢复正常写盘：再按一次返回应当正常退出，并且内容已落盘
        ContentStore.writeOverride = null
        activity.onBackPressedDispatcher.onBackPressed()
        awaitMainIdle { activity.isFinishing }
        assertTrue("恢复后再次返回必须能正常退出", activity.isFinishing)
        assertEquals("正常保存", runBlocking { ContentStore.read() })
    }
}
