package moe.hellowidget

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import moe.hellowidget.databinding.ActivityAboutBinding
import java.util.Locale

/**
 * 关于 / 帮助页（v8.6.0）。
 *
 * 内容全部来自构建期生成的 `assets/readme.html`（README + LICENSE + 第三方许可 + 隐私声明），
 * 以及无 WebView 设备兜底用的 `assets/readme.md`。**运行时零网络请求**：
 *  - JavaScript、文件访问、ContentProvider 访问、DOM Storage 全部关闭；
 *  - `blockNetworkLoads = true`，HTML 里也已经删除了所有图片；
 *  - 只有 http(s)/mailto 链接交给系统浏览器，其余 scheme 一律拦截。
 *
 * v8.6.2：页面第一行是仓库地址（`about_repo`，用户要求），点击走与 WebView 内链接
 * **同一个** `openExternal()` —— 两处若各写一套，放行规则迟早会分叉（一处能开、一处静默）。
 *
 * 不使用 BuildConfig 读版本（很多工程默认关闭 buildConfig）：版本号来自 PackageManager。
 * 不写 configChanges：深浅色切换时 Activity 重建，WebView 重新加载并按新主题着色。
 */
class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding
    private var webView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets(binding.root)
        setupToolbar()
        setupRepoLink()
        showVersion()
        showContent()
    }

    private fun applySystemBarInsets(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun setupToolbar() {
        binding.aboutToolbar.title = getString(R.string.about_title)
        val textColor = ContextCompat.getColor(this, R.color.settings_text)
        binding.aboutToolbar.navigationIcon?.let { DrawableCompat.setTint(it, textColor) }
        binding.aboutToolbar.setNavigationOnClickListener { finish() }
    }

    /**
     * 仓库地址（v8.6.2）：固定放在页面最上方，点击交给系统浏览器。
     *
     * 文本就是 `about_repo_url` 里的 URL 本身，不在这里拼字符串 —— 两种语言看到的是同一个地址。
     * 兜底也是 `openExternal()`：没有浏览器时弹 `about_no_browser`，与 WebView 链接一致。
     */
    private fun setupRepoLink() {
        binding.aboutRepo.setOnClickListener {
            openExternal(Uri.parse(getString(R.string.about_repo_url)))
        }
    }

    /** 唯一的外链出口：http(s)/mailto 交给系统浏览器；没有可用应用时提示，绝不静默。 */
    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.about_no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    /** 版本行：应用名 + versionName + versionCode；必须来自已安装包，而不是 BuildConfig。 */
    private fun showVersion() {
        val info = packageManager.getPackageInfo(packageName, 0)
        val code = PackageInfoCompat.getLongVersionCode(info)
        binding.aboutVersion.text = getString(
            R.string.about_version,
            getString(R.string.app_name),
            info.versionName ?: "?",
            code
        )
    }

    private fun showContent() {
        val html = runCatching {
            assets.open("readme.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
        if (html.isNullOrBlank()) {
            showFallback(getString(R.string.about_load_failed))
            return
        }
        try {
            val view = WebView(this).apply {
                setBackgroundColor(Color.TRANSPARENT)
                this.configureSafely()
                webViewClient = AboutClient()
            }
            webView = view
            binding.aboutContent.addView(
                view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            view.loadDataWithBaseURL(null, themedHtml(html), "text/html", "utf-8", null)
        } catch (_: Throwable) {
            // 某些精简 ROM 没有 WebView 实现（或 WebView 初始化失败）：退回等宽 TextView。
            showFallback(readMarkdownFallback())
        }
    }

    private fun WebView.configureSafely() {
        settings.javaScriptEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.domStorageEnabled = false
        settings.blockNetworkLoads = true
        settings.loadsImagesAutomatically = false
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.setSupportZoom(false)
    }

    private fun readMarkdownFallback(): String = runCatching {
        assets.open("readme.md").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrElse { getString(R.string.about_load_failed) }

    /** WebView 真正不可用时：等宽 TextView 显示 README 原文；至少内容还在。 */
    private fun showFallback(text: String) {
        webView?.let { old ->
            binding.aboutContent.removeView(old)
            old.destroy()
        }
        webView = null
        val fallback = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.settings_text))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setText(text)
        }
        binding.aboutContent.addView(
            fallback,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
    }

    /**
     * 只有页内锚点允许留在 WebView；http(s)/mailto 交给系统浏览器。
     * 其余 scheme（file/content/intent 等）直接拦截，避免本地文档变成任意跳板。
     */
    private inner class AboutClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            return handleUrl(request?.url)
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            if (request?.isForMainFrame == true) {
                showFallback(readMarkdownFallback())
            }
        }

        private fun handleUrl(uri: Uri?): Boolean {
            if (uri == null) return false
            return when (uri.scheme?.lowercase(Locale.US)) {
                null, "about", "data" -> false
                "http", "https", "mailto" -> {
                    openExternal(uri)
                    true
                }

                else -> true
            }
        }
    }

    /** 把构建期占位符换成当前深浅色主题色；统一输出 #RRGGBB（丢掉 alpha）。 */
    private fun themedHtml(html: String): String {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return html
            .replace("{{THEME}}", if (night) "dark" else "light")
            .replace("{{BG}}", hex(ContextCompat.getColor(this, R.color.settings_bg)))
            .replace("{{FG}}", hex(ContextCompat.getColor(this, R.color.settings_text)))
            .replace("{{MUTED}}", hex(ContextCompat.getColor(this, R.color.settings_secondary)))
            .replace("{{LINK}}", hex(ContextCompat.getColor(this, R.color.about_link)))
            .replace("{{CODE_BG}}", hex(ContextCompat.getColor(this, R.color.settings_panel)))
            .replace("{{BORDER}}", hex(ContextCompat.getColor(this, R.color.settings_divider)))
    }

    private fun hex(color: Int): String = String.format(Locale.US, "#%06X", 0xFFFFFF and color)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        webView?.stopLoading()
        webView?.destroy()
        webView = null
        super.onDestroy()
    }
}
