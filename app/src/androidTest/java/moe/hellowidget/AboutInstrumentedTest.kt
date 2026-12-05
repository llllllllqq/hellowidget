package moe.hellowidget

import android.app.Activity
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v8.6.0 关于页的真实设备级回归。
 *
 * 覆盖四件事：
 *  1. 设置页最底部的问号按钮确实存在、在「恢复默认设置」下方，点击能进入 AboutActivity；
 *     返回后 AboutActivity 离开（回到设置页）；
 *  2. APK 里的构建期资源完整、离线：readme.html 足够大，含 MIT/Apache/隐私锚点，
 *     不含 img/script；readme.md 兜底文件存在；
 *  3. 关于页顶栏确实是 56dp，版本行确实显示当前安装包的 versionName；
 *  4. v8.6.2：仓库链接在页面第一行（版本行之上），文本就是仓库 URL 且可点击。
 */
@RunWith(AndroidJUnit4::class)
class AboutInstrumentedTest {

    @Test
    fun settingsHelpButton_isBelowReset_opensAbout_andBackReturns() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = instrumentation.addMonitor(AboutActivity::class.java.name, null, false)
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { activity ->
                    val reset = activity.findViewById<View>(R.id.btn_reset)
                    val help = activity.findViewById<View>(R.id.helpButton)
                    assertTrue("关于入口必须存在且已完成布局", help != null && help.height > 0)
                    assertTrue(
                        "关于入口必须在设置页最底部（恢复默认设置下方）",
                        help.top >= reset.bottom
                    )
                    help.requestRectangleOnScreen(Rect(0, 0, help.width, help.height), true)
                    help.performClick()
                }

                val about = monitor.waitForActivityWithTimeout(5_000)
                assertNotNull("点击关于入口必须启动 AboutActivity", about)
                val aboutActivity = about!!

                // 等 AboutActivity 的版本行完成布局（也证明页面确实起来了）
                var versionText: String? = null
                val deadline = SystemClock.uptimeMillis() + 5_000
                while (SystemClock.uptimeMillis() < deadline && versionText.isNullOrBlank()) {
                    aboutActivity.runOnUiThread {
                        versionText = aboutActivity.findViewById<TextView>(R.id.about_version)
                            ?.text
                            ?.toString()
                    }
                    if (versionText.isNullOrBlank()) SystemClock.sleep(50)
                }
                assertTrue("关于页版本行必须有内容", !versionText.isNullOrBlank())

                aboutActivity.runOnUiThread { aboutActivity.onBackPressed() }
                val backDeadline = SystemClock.uptimeMillis() + 5_000
                while (SystemClock.uptimeMillis() < backDeadline && !aboutActivity.isFinishing) {
                    SystemClock.sleep(50)
                }
                assertTrue("返回后 AboutActivity 必须结束并回到设置页", aboutActivity.isFinishing)
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test
    fun aboutAssets_areCompleteAndOffline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val html = context.assets.open("readme.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val md = context.assets.open("readme.md").bufferedReader(Charsets.UTF_8).use { it.readText() }

        assertTrue("readme.html 必须至少 8 KB，实际 ${html.toByteArray().size}", html.toByteArray().size >= 8192)
        assertTrue("必须包含二级标题", html.contains("<h2"))
        assertTrue("必须包含 MIT License", html.contains("MIT License"))
        assertTrue("必须包含 Apache License", html.contains("Apache License"))
        assertTrue("必须有隐私锚点", html.contains("id=\"privacy\""))
        assertTrue("LICENSE 链接必须改成页内锚点", html.contains("href=\"#license\""))
        assertTrue("关于页不允许图片", !html.contains("<img", ignoreCase = true))
        assertTrue("关于页不允许脚本", !html.contains("<script", ignoreCase = true))
        assertTrue("readme.md 兜底文件必须存在且非空", md.isNotBlank())
    }

    @Test
    fun aboutPage_has56dpToolbar_andShowsInstalledVersion() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val toolbar = activity.findViewById<View>(R.id.about_toolbar)
                val expected56 = (56 * activity.resources.displayMetrics.density).toInt()
                assertEquals("关于页顶栏必须是 56dp", expected56, toolbar.height)

                val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
                val versionName = info.versionName
                assertNotNull("安装包必须有 versionName", versionName)
                val shown = activity.findViewById<TextView>(R.id.about_version).text.toString()
                assertTrue(
                    "版本行必须显示当前 versionName（显示=$shown，期望包含=$versionName）",
                    shown.contains(versionName!!)
                )
            }
        }
    }

    /**
     * v8.6.2：仓库地址必须是关于页的**第一行**（版本行之上），文本就是仓库 URL。
     *
     * 不点击它：点击走 `ACTION_VIEW`，模拟器里有没有浏览器、弹出哪个界面都不稳定；
     * 这里只钉用户可见的契约「位置 + 内容 + 可点击」，真正打开浏览器属系统行为。
     */
    @Test
    fun aboutPage_repoLink_isFirstRow_andPointsToRepository() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val repo = activity.findViewById<TextView>(R.id.about_repo)
                val version = activity.findViewById<TextView>(R.id.about_version)
                assertNotNull("关于页必须有仓库链接行", repo)

                val text = repo.text.toString()
                assertTrue(
                    "链接文本必须是仓库地址（实际=$text）",
                    text.startsWith("https://github.com/llllllllqq/hellowidget")
                )
                assertTrue("仓库链接必须可点击", repo.isClickable)
                assertTrue(
                    "仓库链接必须在版本行之上，也就是页面第一行" +
                        "（repo.top=${repo.top}，version.top=${version.top}）",
                    repo.height > 0 && version.height > 0 && repo.top < version.top
                )
            }
        }
    }
}
