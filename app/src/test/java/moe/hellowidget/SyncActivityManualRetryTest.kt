package moe.hellowidget

import android.Manifest
import android.app.Application
import android.content.Context
import moe.hellowidget.sync.SyncConfig
import moe.hellowidget.sync.SyncRetry
import moe.hellowidget.sync.SyncSettings
import moe.hellowidget.sync.WebDavError
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * 2026-12-06 审计 C-03：同步设置页的「立即同步」也必须排系统兜底任务。
 *
 * 保存路径一直有 `SyncRetry.schedule`；手动同步旧实现只起前台服务，首次配置后失败
 * 没有任何持久化任务记得“还欠一次上传”。这里直接点按钮，断言任务真的排上。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class SyncActivityManualRetryTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app).grantPermissions(Manifest.permission.RECEIVE_BOOT_COMPLETED)
        SyncSettings.setEnabled(context, true)
        SyncSettings.saveConfig(
            context,
            SyncConfig(
                baseUrl = "http://127.0.0.1:1/dav/",
                fileName = "note.txt",
                username = "u",
                password = "p"
            )
        )
        SyncRetry.cancel(context)
    }

    @After
    fun tearDown() {
        SyncRetry.cancel(context)
        SyncSettings.resetRuntimeState(context)
    }

    @Test
    fun failedStatus_showsThePersistedDetail() {
        SyncSettings.recordFailure(context, WebDavError.UNAUTHORIZED, "401 bad token")

        val activity = Robolectric.buildActivity(SyncActivity::class.java).setup().get()
        val status = activity.findViewById<android.widget.TextView>(R.id.sync_status).text.toString()

        assertTrue("状态区必须显示落盘的失败详情，实际：$status", status.contains("401 bad token"))
    }

    @Test
    fun manualSync_schedulesThePersistentRetryJob() {
        val activity = Robolectric.buildActivity(SyncActivity::class.java).setup().get()

        activity.findViewById<android.view.View>(R.id.sync_now).performClick()

        assertTrue(
            "「立即同步」必须和保存路径一样有 JobScheduler 兜底，否则首次配置后失败只能清后台",
            SyncRetry.isScheduled(context)
        )
    }
}
