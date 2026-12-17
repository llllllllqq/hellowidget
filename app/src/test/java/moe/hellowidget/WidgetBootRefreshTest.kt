package moe.hellowidget

import android.content.Intent
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * v8.8.1：重启解锁后的补刷入口必须真的声明在 Manifest 里。
 *
 * 背景：Android 17 的旧 Intent 适配器转换可能让重启后的更新变成空集合；
 * 除了 API 31+ 改成直接集合项外，还保留 BOOT_COMPLETED 补刷作为第二道保险。
 * 这个测试只钉声明（CI 无法模拟真实重启与桌面绑定），真机时序需用户验收。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetBootRefreshTest {

    @Test
    fun widgetUpdateReceiver_listensToPackageReplacedAndBootCompleted() {
        val manifest = manifestRoot()
        val receivers = manifest.getElementsByTagName("receiver")
        var found: Element? = null
        for (i in 0 until receivers.length) {
            val receiver = receivers.item(i) as Element
            if (receiver.getAttribute("android:name") == ".WidgetUpdateReceiver") {
                found = receiver
                break
            }
        }
        assertTrue("Manifest 必须声明 .WidgetUpdateReceiver", found != null)

        val actions = found!!.getElementsByTagName("action")
        val names = (0 until actions.length).map {
            (actions.item(it) as Element).getAttribute("android:name")
        }
        assertTrue(
            "包更新后必须补刷（v8.6.1）",
            names.contains(Intent.ACTION_MY_PACKAGE_REPLACED)
        )
        assertTrue(
            "重启解锁后必须补刷（v8.8.1，兜底 Android 17 / HyperOS 4 的透明占位）",
            names.contains(Intent.ACTION_BOOT_COMPLETED)
        )
    }

    @Test
    fun receiveBootCompletedPermissionIsDeclaredForTheRefresh() {
        val manifest = manifestRoot()
        val permissions = manifest.getElementsByTagName("uses-permission")
        val names = (0 until permissions.length).map {
            (permissions.item(it) as Element).getAttribute("android:name")
        }
        assertTrue(
            "manifest receiver 要收 BOOT_COMPLETED，必须声明 RECEIVE_BOOT_COMPLETED",
            names.contains(android.Manifest.permission.RECEIVE_BOOT_COMPLETED)
        )
    }

    @Test
    fun widgetRefreshJobService_isDeclaredWithBindJobServicePermission() {
        val manifest = manifestRoot()
        val services = manifest.getElementsByTagName("service")
        var found: Element? = null
        for (i in 0 until services.length) {
            val service = services.item(i) as Element
            if (service.getAttribute("android:name") == ".WidgetRefreshJobService") {
                found = service
                break
            }
        }
        assertTrue("Manifest 必须声明 .WidgetRefreshJobService", found != null)
        assertTrue(
            "延迟刷新任务必须只允许系统绑定（BIND_JOB_SERVICE）",
            found!!.getAttribute("android:permission") ==
                android.Manifest.permission.BIND_JOB_SERVICE
        )
        assertTrue(
            "JobService 不应导出",
            found!!.getAttribute("android:exported") == "false"
        )
    }

    @Test
    fun receiver_handlesBootCompletedWithoutCrashing() {
        WidgetUpdateReceiver().onReceive(
            RuntimeEnvironment.getApplication(),
            Intent(Intent.ACTION_BOOT_COMPLETED)
        )
    }

    private fun manifestRoot(): Element {
        val file = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.isFile }
            ?: error("找不到 AndroidManifest.xml（当前工作目录：${File(".").absolutePath}）")
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
    }
}
