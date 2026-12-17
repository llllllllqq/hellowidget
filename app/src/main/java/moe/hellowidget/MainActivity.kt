package moe.hellowidget

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import moe.hellowidget.databinding.ActivityMainBinding
import moe.hellowidget.sync.SyncDiagnostics
import moe.hellowidget.sync.SyncLauncher
import moe.hellowidget.sync.SyncRetry
import moe.hellowidget.sync.SyncSettings
import moe.hellowidget.sync.SyncTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    /**
     * 撤回历史（v7.7）。放在 ViewModel 里 → 旋转 / 深色模式重建后依然可用，
     * 见 [UndoHistoryViewModel] 的说明。
     */
    private val undoViewModel: UndoHistoryViewModel by viewModels()

    /**
     * v8.5.5：首次启动时的通知权限请求。
     *
     * 拒绝后同步照常跑（只是没有通知栏进度），因此回调里**不打断**用户：
     * 只有系统已经标记「不再询问」时才再给一次「去设置」的引导；
     * 其余情况只把焦点和输入法还给编辑器。
     */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            awaitingNotificationPermission = false
            notificationPromptActive = false
            if (!granted && NotificationPermissionPrompt.isPermanentlyDenied(this)) {
                showNotificationSettingsDialog()
            } else {
                restoreEditorAfterPermissionPrompt()
            }
        }

    private val undoHistory: UndoHistory get() = undoViewModel.history

    /** 顶部导航栏里的「撤回」动作项；创建菜单后持有，用于实时切换可用状态 */
    private var undoMenuItem: MenuItem? = null

    /** 已记录的可撤回步数（0 = 内容已回到刚打开时的样子）；供单测观察撤回历史 */
    @VisibleForTesting
    internal val undoDepth: Int get() = undoHistory.size

    /** 异步加载内容是否已完成（true = 磁盘内容已成功读入/确认可以保存） */
    private var loadCompleted = false

    /** 磁盘内容是否已经成功读入（由 [onContentLoaded] 置位；系统恢复的文本由框架直接写入，不走这里） */
    private var contentLoaded = false

    /**
     * 系统恢复实例状态（[onRestoreInstanceState]）是否已经发生。
     *
     * 为什么需要这个闸门：撤回历史只能记录**用户**造成的文本变更，而系统重建时框架会把
     * 保存的文本 `setText` 回来 —— 这同样会触发 TextWatcher。异步读盘若比系统恢复先完成
     * （真机/CI 上都观测到过），旧的收尾逻辑已经把撤回监听挂上、编辑器也已解禁，随后的
     * 系统恢复就被记成一次「用户编辑」，重建后 `undoDepth` 从 1 变成 2
     * （[moe.hellowidget.MainActivityUndoTest] 的偶发失败，v8.5.2 修复）。
     *
     * [onPostCreate] 在 `restoreInstanceState` 之后（真实 Android 与 Robolectric 一致），
     * 因此用它作为「系统恢复已完成」的证据。它只用来闸住**撤回监听器**的挂载；
     * 编辑器解禁 / 聚焦 / 输入法仍在 [onContentLoaded] 里按原顺序立即执行。
     */
    private var postCreateDone = false

    /** 撤回监听器是否已经挂到当前 Activity 的编辑器上（每个 Activity 只挂一次） */
    private var undoListenerAttached = false

    /**
     * v8.4.0：读盘是否**失败过**（`ContentRead.Failed`）。
     *
     * 读失败和"便签是空的"必须分开处理：读失败时编辑器保持禁用、且**任何保存路径都拒绝写盘**
     * （见 [saveContent] / [shouldPersist]），否则会把磁盘上唯一那份内容覆盖成空。
     */
    private var loadFailed = false

    /**
     * 本次是否为「全新进入应用」（false = 系统重建：旋转 / 深色模式切换 / 进程恢复）。
     * 只影响光标位置：全新进入时按设计放到第一行行首，系统重建时保留框架恢复出来的选区。
     */
    private var freshEntry = false

    /**
     * 已向系统发出「弹出输入法」请求的次数。
     *
     * Robolectric/JVM 里没有真实输入法，单测只能验证**请求时机**（加载完成后、且仅一次）；
     * 输入法在真机上究竟有没有弹出来，由 androidTest 里的模拟器仪器化测试覆盖。
     */
    @VisibleForTesting
    internal var imeRequestCount = 0
        private set

    /**
     * 编辑器文本是否发生过变更。
     *
     * 名字沿用历史叫法，但**不要**把它理解成「用户亲手敲过字」：注册在编辑器上的
     * TextWatcher 对程序化 `setText` 同样会触发（例如系统恢复实例状态、测试里注入内容）。
     * 当前用途只有「内容是否已经就绪、可以安全写盘」这一判断（见 [shouldPersist]）——
     * 读盘完成前，只要文本被任何来源改过，就不能拿空编辑器覆盖磁盘。
     */
    private var editorTouched = false

    /** 返回键退出流程是否已开始（防重入；也用于区分 onStop 的来源） */
    private var exitingByBack = false

    /** 是否正在打开设置页（onStop 时用于区分「切后台」与「应用内跳转」，避免误弹 Toast） */
    private var openingSettings = false

    /** 本次离开（失焦/Home/多任务键）是否已保存过，防止重复保存 */
    private var savedOnLeave = false

    /**
     * v8.5.5：通知权限说明框 / 系统权限弹窗是否正在占用窗口焦点。
     *
     * 这些弹窗会让 Activity 收到 `onWindowFocusChanged(false)`，而本应用把失焦当成「用户离开」
     * 并保存。首次启动时内容刚读完，如果不抑制，用户还没编辑就会写盘并触发一次自动上传
     * （违反「打开应用只读盘」）。抑制只覆盖权限流程，用户真正按 Home / 返回时照常保存。
     */
    private var notificationPromptActive = false

    /** 已经 `launch()` 系统权限请求：等回调期间必须继续抑制，不能因弹窗关闭的瞬间失焦而保存。 */
    private var awaitingNotificationPermission = false

    /** 最近一次记录的夜间模式标志位（Configuration.UI_MODE_NIGHT_MASK），用于检测深色模式切换 */
    private var lastNightMode = -1

    /** 深色模式切换触发的自动保存是否进行中（防重复触发） */
    private var nightSwitchSaving = false

    /** 「已达最大长度」提示的限流时间戳，避免连续输入时 Toast 刷屏 */
    private var lastTooLongToastAt = 0L

    /**
     * 内容长度上限（字符）。
     *
     * v8.4.0：100,000 → **10,000**（用户决定）。理由是"以桌面小部件显示为主"：
     * 10,000 字 ≈ 约 30KB UTF-8（中文），比小部件能展示的量高两个数量级；
     * 同时把单次写盘、内存峰值、旋转时的实例状态都压到很小。
     * 撤回次数仍然**不设上限**（用户要求），这里只限制正文本身。
     *
     * 注意这个上限是**输入层**约束（InputFilter）：磁盘上历史遗留的超长内容仍会
     * 完整加载（见 [installLoadedContent]），只是"只能删不能加"。
     */
    private val maxLengthFilter = InputFilter { source, start, end, dest, dstart, dend ->
        val inserted = end - start
        val keep = MAX_CONTENT_CHARS - (dest.length - (dend - dstart))
        when {
            // 纯删除永远放行（也不提示）：超限内容的唯一出路就是删减
            inserted == 0 -> null
            keep <= 0 -> {
                notifyTooLong()
                ""
            }
            keep >= inserted -> null // 未超限，放行
            else -> {
                notifyTooLong()
                source.subSequence(start, start + keep)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // savedInstanceState == null ⇔ 全新进入应用；非 null ⇔ 系统重建（旋转/深色模式/进程恢复）
        freshEntry = savedInstanceState == null
        // targetSdk 35 起系统强制边到边（Android 15+），必须自行消费系统栏 insets
        enableEdgeToEdge()

        // 记录当前夜间模式位，之后仅在夜间模式真正变化时才触发切换流程
        lastNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets(binding.root)
        // 顶部导航栏（v7.7）：设置 / WebDAV 同步 / 立即上传 / 撤回 四个入口都在这里
        setSupportActionBar(binding.toolbar)

        // 加载完成前禁止编辑：避免「用户已输入但磁盘旧内容尚未读入」时，
        // 把磁盘上的旧内容覆盖成用户刚敲的几个字（另一种形式的数据丢失）。
        // 正常情况读盘只有几毫秒，用户无感知。
        binding.editor.isEnabled = false
        binding.editor.filters = arrayOf(maxLengthFilter)

        // 标记用户输入（主线程串行执行，天然无竞态）。
        // afterTextChanged 在所有 watcher 的 onTextChanged 之后执行，
        // 因此此刻撤回历史已经记下这一步，可以安全刷新「撤回」的可用状态。
        binding.editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                editorTouched = true
            }

            override fun afterTextChanged(s: Editable?) {
                refreshUndoAction()
            }
        })

        // 异步恢复上次保存的内容
        lifecycleScope.launch {
            // v8.4.0：读盘结果分成「读到内容（空便签也是合法内容）」与「读失败」两种，
            // 不再把失败压成空串。失败时进入"禁止保存"的降级状态（见 onContentLoadFailed）。
            when (val read = withContext(Dispatchers.IO) { ContentStore.readResult() }) {
                is ContentRead.Failed -> onContentLoadFailed(read.cause)
                is ContentRead.Success -> onContentLoaded(read.text)
            }
        }

        installBackHandler()
    }

    /**
     * 系统恢复完成后的闸门（见 [postCreateDone]）。
     *
     * [android.app.Activity.onPostCreate] 在 `restoreInstanceState` 之后执行（真实 Android 与
     * Robolectric 的 recreate 顺序一致）：只有到这里，撤回监听器才允许挂到编辑器上。
     */
    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        postCreateDone = true
        attachUndoListenerIfReady()
    }

    /**
     * 撤回监听器的**唯一**挂载点：必须同时满足「磁盘内容已就位」（[contentLoaded]）与
     * 「系统恢复已完成」（[postCreateDone]）。
     *
     * 正常情况下内容在 `onPostCreate` 之后才读完，于是由 [onContentLoaded] 走到这里；
     * 若异步读盘比系统恢复还快（真机/CI 都观测到过这个交错），这里会先跳过，
     * 等 [onPostCreate] 再挂 —— 否则随后的系统恢复 `setText` 会被记成一次用户编辑。
     */
    private fun attachUndoListenerIfReady() {
        if (undoListenerAttached || !postCreateDone || !contentLoaded) return
        undoListenerAttached = true
        binding.editor.addTextChangedListener(undoHistory)
    }

    /**
     * 磁盘内容读取成功后的收尾：装内容、挂撤回监听、解禁编辑、聚焦、按需提示。
     *
     * 撤回监听器只经由 [attachUndoListenerIfReady] 挂载 —— 它内部会等系统恢复完成，
     * 避免「系统重建恢复的文本」被当成一次用户编辑（`undoDepth` 偶发 1→2 的根因）。
     *
     * v8.4.0 起「损坏提示」也在这里：损坏可能发生在小组件/后台进程的首次读取里，
     * 用户当时不在编辑页；[ContentStore.takeCorruptionNotice] 把那个事件留到这一刻，
     * 提示一次即清除（同一个损坏事件不会反复打扰）。
     */
    private fun onContentLoaded(savedText: String) {
        loadCompleted = true
        loadFailed = false
        if (!editorTouched) {
            installLoadedContent(savedText)
        }
        contentLoaded = true
        // 撤回历史的记录器必须在「初始内容就位」且「系统恢复已完成」之后才挂上：
        // 否则「读盘写入」或「系统重建恢复文本」会被当成一次用户编辑，
        // 撤回就会一路退成空文本，而不是回到刚打开时的内容。
        attachUndoListenerIfReady()
        // 顺序很重要：先解禁编辑（disabled 的 View 拿不到焦点），再聚焦，最后才定位光标
        binding.editor.isEnabled = true
        binding.editor.requestFocus()
        // 光标定位必须放在 requestFocus() **之后**：EditText 获得焦点时框架会按
        // 「获得焦点默认行为」把光标带到文末（Editor.onFocusChanged → MovementMethod.onTakeFocus），
        // 聚焦前设的选区会被这次行为覆盖（已由 MainActivityEntryTest 固化）。
        // 只在全新进入应用时置 0；系统重建（旋转/深色模式/进程恢复）不动选区，
        // 保留框架恢复出来的光标位置。
        if (freshEntry) {
            binding.editor.setSelection(0)
        }
        requestImeShow()
        // 上次运行期间是否检测到内容文件损坏（CRC 校验失败 → 已保留现场并重建为空）
        ContentStore.takeCorruptionNotice(applicationContext)?.let { backupFile ->
            Log.w(TAG, "上次检测到内容文件损坏，现场=${backupFile.ifEmpty { "未留下" }}")
            toast(getString(R.string.content_corrupted_rebuilt, backupFile.ifEmpty { "—" }))
        }
        // v8.2.0：打开应用**只读盘**，不检测、不上传。v7.8 起这里会算一次内容哈希并点亮
        // 「立即上传」按钮上的橙点，那条链路现已随橙点一起删除（用户要求精简功能）——
        // 现在打开应用只做一件事：把磁盘上的内容显示出来。
        // v8.0.1：打开应用是唯一"人一定在看"的时刻，顺手把系统侧的证据记一行：
        // 当前待机分桶 / 兜底任务是否待执行 / 系统说它为什么还没跑 / 上次自动上传是怎么启动的。
        // 排查「保存了却没传上去」时，这一行往往就够了。
        SyncDiagnostics.logSnapshot(applicationContext, "打开应用")
        Log.i(
            TAG,
            "上次自动上传通道：${SyncSettings.launchNote(applicationContext).ifEmpty { "无记录" }}"
        )
        maybeAskNotificationPermission()
    }

    /**
     * v8.5.5：首次启动检查通知权限，缺权限时先说明用途再申请。
     *
     * 只在**全新进入应用**时走一次（`freshEntry` + 持久化标记），系统重建（旋转 / 深色模式 /
     * 进程恢复）不会重复弹。先显示自己的说明框而不是直接弹系统框，是官方推荐的做法：
     * 系统框只说「是否允许发送通知」，不说为什么要它；本应用的用途是 WebDAV 上传进度，
     * 用户拒绝也完全不影响保存与同步。点「开启通知」后才拉起系统权限弹窗。
     *
     * API 32 及以下没有 `POST_NOTIFICATIONS` 运行时权限，只能引导到系统设置；API 33+ 但
     * 用户在系统里关掉了全部通知时同理（运行时权限已经给了，重新请求不会有弹窗）。
     */
    private fun maybeAskNotificationPermission() {
        if (!freshEntry) return
        if (NotificationPermissionPrompt.hasBeenAsked(this)) return
        // 先落标记：无论用户点「开启」还是「暂不」，都不再自动问第二次。
        NotificationPermissionPrompt.markAsked(this)
        if (NotificationPermissionPrompt.notificationsEnabled(this)) return
        // 说明框会夺走窗口焦点；抑制「失焦即保存」，否则首次启动会在用户没编辑时写盘/自动上传。
        notificationPromptActive = true
        AlertDialog.Builder(this)
            .setTitle(R.string.notification_permission_title)
            .setMessage(R.string.notification_permission_message)
            .setPositiveButton(R.string.notification_permission_enable) { _, _ ->
                if (NotificationPermissionPrompt.canRequestRuntimePermission(this)) {
                    awaitingNotificationPermission = true
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    // 去系统设置：抑制保持到 onResume 从设置页回来
                    NotificationPermissionPrompt.openNotificationSettings(this)
                }
            }
            .setNegativeButton(R.string.notification_permission_not_now) { _, _ ->
                notificationPromptActive = false
            }
            // 返回键/点外部取消（没有选择）：权限流程结束，恢复正常的失焦保存
            .setOnCancelListener { notificationPromptActive = false }
            .setOnDismissListener { restoreEditorAfterPermissionPrompt() }
            .show()
    }

    /**
     * 权限被永久拒绝后的唯一出路：系统不会再次弹窗，只能去设置页手动打开。
     * 只在 `isPermanentlyDenied` 时调用，避免用户刚点一次「不允许」就被第二个框追着问。
     */
    private fun showNotificationSettingsDialog() {
        if (isFinishing || isDestroyed) return
        notificationPromptActive = true
        AlertDialog.Builder(this)
            .setTitle(R.string.notification_permission_denied_title)
            .setMessage(R.string.notification_permission_denied_message)
            .setPositiveButton(R.string.notification_permission_open_settings) { _, _ ->
                // 去系统设置：抑制保持到 onResume 从设置页回来
                NotificationPermissionPrompt.openNotificationSettings(this)
            }
            .setNegativeButton(android.R.string.ok) { _, _ ->
                notificationPromptActive = false
            }
            .setOnCancelListener { notificationPromptActive = false }
            .setOnDismissListener { restoreEditorAfterPermissionPrompt() }
            .show()
    }

    /**
     * 权限相关弹窗会短暂抢走窗口焦点，关掉后把焦点与输入法还给编辑器。
     * 首次启动本来就该「打开即输入」，不该因为一次权限询问让用户再点一下编辑区。
     */
    private fun restoreEditorAfterPermissionPrompt() {
        if (isFinishing || isDestroyed) return
        if (!binding.editor.isEnabled) return
        binding.editor.requestFocus()
        requestImeShow()
    }

    /**
     * v8.4.0：把磁盘内容放进编辑器。
     *
     * 为什么**临时摘掉长度过滤器**：上限从 100,000 降到 10,000 之后，磁盘上可能还躺着
     * 更长历史内容。`TextView.setText` 是否套用 `InputFilter` 属于框架细节，与其依赖它，
     * 不如显式摘掉过滤器再写入 —— 保证**一个字都不丢**。装回过滤器后，[maxLengthFilter]
     * 的"只能删不能加"生效：用户可以删减到上限以下，但无法再增加。
     * 超限时给一次明确提示，否则用户只会看到"打不进字"。
     */
    private fun installLoadedContent(text: String) {
        val filters = binding.editor.filters
        binding.editor.filters = emptyArray()
        try {
            binding.editor.setText(text)
        } finally {
            binding.editor.filters = filters
        }
        if (text.length > MAX_CONTENT_CHARS) {
            Log.w(TAG, "正文 ${text.length} 字超过新上限 $MAX_CONTENT_CHARS：完整加载，只能删减")
            toast(getString(R.string.editor_over_limit_after_upgrade, text.length, MAX_CONTENT_CHARS))
        }
    }

    /**
     * v8.4.0：读盘失败时的降级状态。
     *
     * 关键决定：**禁止一切保存**（[shouldPersist] 为 false、[saveContent] 直接拒绝），
     * 编辑器保持禁用。宁可让用户看到"读取失败、本次无法编辑"，也绝不能用空内容
     * 覆盖磁盘上唯一那份内容 —— 那是审计里最严重的静默数据丢失路径。
     */
    private fun onContentLoadFailed(cause: Throwable) {
        loadFailed = true
        loadCompleted = false
        binding.editor.isEnabled = false
        binding.editor.setText("")
        Log.e(TAG, "读取磁盘内容失败：本次禁止保存，避免覆盖磁盘内容", cause)
        toast(getString(R.string.editor_load_failed))
    }

    /**
     * 返回键退出：异步原子写盘 → 写盘结果确认后收尾 → **成功才** finish()。
     *
     * v8.4.0：写盘失败时**不再关窗**（审计 P0-3）。之前无论成败都 `finish()`，
     * 于是磁盘写满这类失败会把用户正在编辑的内容随 Activity 一起销毁；
     * 现在失败时留在编辑页（提示已由 saveContent 弹出），内容还在屏幕上，
     * 用户可以再按一次返回重试，或先把内容复制出去。
     */
    private fun installBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (exitingByBack) return // 防重入：保存/退出流程进行中忽略再次返回
                exitingByBack = true
                if (shouldPersist()) {
                    saveContent(
                        notifyFailure = true,
                        syncTrigger = SyncTrigger.CLOSE_EDITOR,
                        reason = SaveReason.BACK
                    ) { ok ->
                        if (ok) {
                            finish()
                        } else {
                            exitingByBack = false
                            Log.w(TAG, "返回键保存失败：留在编辑页，内容未销毁（可再次按返回重试）")
                        }
                    }
                } else {
                    // 尚未加载出任何内容且用户没输入过：磁盘上已有完整数据，无需保存，
                    // 因此也**不触发上传**（v7.8：上传只跟在「保存」后面）
                    finish()
                }
            }
        })
    }

    // ------------------------------------------------------------ 顶部导航栏

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        undoMenuItem = menu.findItem(R.id.action_undo)
        refreshUndoAction()
        // 图标 tint 要跟着编辑器的文字色走（见 [applyTopBarColors]）。菜单刚装载完就上一次色，
        // 免得第一帧里出现"主题默认的白图标"——底色现在已经不是紫色了，白图标会直接看不见。
        applyTopBarColors()
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        // 打开设置页（小组件外观 + 编辑器配色）
        R.id.action_appearance -> {
            openSettingsAfterSaving(Intent(this, SettingsActivity::class.java))
            true
        }
        // 打开 WebDAV 同步设置页
        R.id.action_webdav -> {
            openSettingsAfterSaving(SyncActivity.intent(this))
            true
        }
        // 立即上传：先落盘再以 MANUAL 触发（用户当下意图，不并入正在执行的那一趟同步）
        R.id.action_upload -> {
            uploadToCloudNow()
            true
        }
        R.id.action_undo -> {
            undoLastEdit()
            true
        }

        else -> super.onOptionsItemSelected(item)
    }

    /** 「撤回」的可用状态 = 还有可撤回的编辑（false 时动作项置灰；撤回次数不设上限） */
    private fun refreshUndoAction() {
        undoMenuItem?.isEnabled = undoHistory.canUndo
    }

    /**
     * 撤回一步。
     *
     * 撤回的终点是「刚打开应用（或系统重建恢复）时的内容」：历史里的每一步都记着
     * 那次编辑之前的文本，反向套用一遍就精确回到最初状态（见 [UndoHistory]）。
     */
    private fun undoLastEdit() {
        if (!binding.editor.isEnabled) return // 内容尚未加载完，此时没有可撤回的编辑
        val caret = undoHistory.undo(binding.editor.text) ?: return
        binding.editor.setSelection(caret)
        refreshUndoAction()
    }

    /**
     * 打开设置/同步页前先落盘：写盘失败就留在编辑页，不能把未保存内容带进后台。
     *
     * 旧实现先 `startActivity()`，再把保存交给 `onStop()`；而 `openingSettings=true` 时
     * `onStop()` 用 `notifyFailure=false` 静默保存。于是写盘失败时用户看不到任何提示，
     * 编辑页已被设置页覆盖；若进程随后被回收，未落盘内容就丢了（2026-12-06 审计 C-02）。
     *
     * 关键时序：
     *  - 先置 `openingSettings`、`savedOnLeave`，避免保存期间 `onStop()` 再触发一次；
     *  - 保存成功后才 `startActivity()`；失败则清回标志、留在编辑页（仍在前台时由
     *    [saveContent] 弹 Toast；若保存期间用户已按 Home，则不再往后台补弹）；
     *  - 保存与同步启动仍在 Activity 可见时完成，不依赖 `onStop()` 的 FGS 豁免窗口。
     */
    private fun openSettingsAfterSaving(intent: Intent) {
        if (openingSettings) return
        openingSettings = true
        if (!shouldPersist()) {
            // 还没加载出内容、用户也没输入过：磁盘上已有完整数据，无需保存
            startActivity(intent)
            return
        }
        savedOnLeave = true
        saveContent(
            notifyFailure = true,
            syncTrigger = SyncTrigger.CLOSE_EDITOR,
            reason = SaveReason.SETTINGS
        ) { ok ->
            if (ok) {
                startActivity(intent)
            } else {
                savedOnLeave = false
                openingSettings = false
            }
        }
    }

    /**
     * 「立即上传到云端」。
     *
     * 先把编辑器里的当前内容原子落盘，再用 [SyncTrigger.MANUAL] 触发同步：
     * 同步读的是磁盘上的内容，不先落盘就会把**旧内容**推上云端（而且看起来「同步成功」）。
     * MANUAL 是用户明确的当下意图，因此**永不并入**正在执行的那一趟同步（自己走一趟等锁）。
     *
     * v8.5.3：读盘尚未完成时 [saveContent] 会拒绝保存并提示「内容还在加载」，
     * 不会把空编辑器内容落盘或推上云端。
     */
    private fun uploadToCloudNow() {
        if (!SyncLauncher.isReady(this)) {
            Toast.makeText(this, R.string.sync_upload_not_ready, Toast.LENGTH_SHORT).show()
            return
        }
        saveContent(
            notifyFailure = true,
            syncTrigger = SyncTrigger.MANUAL,
            reason = SaveReason.MANUAL
        )
    }

    /**
     * 是否可以保存编辑器内容。
     *
     * 关键修复：旧实现只看 `loadCompleted`，导致「加载尚未完成、但用户已经输入」时
     * 三条保存路径全部跳过，用户敲的字被静默丢弃。
     * 现在只要用户输入过（`editorTouched`）就一定会保存；
     * 而「编辑器在加载完成前禁用」保证了此时编辑器里的内容就是完整的（要么是刚读到的
     * 旧内容，要么是系统恢复的实例状态），不会用残缺内容覆盖磁盘。
     *
     * v8.4.0：**读盘失败时一律不保存**（`loadFailed`）—— 读失败意味着编辑器里的内容
     * 不代表磁盘内容，此时任何保存都可能把磁盘上唯一那份内容覆盖成空。
     *
     * v8.5.3：**内容还没就绪时也拒绝保存**（`!loadCompleted && !editorTouched`）。
     * 这是给「立即上传」这类不经过 [shouldPersist] 的入口补的最后一道闸门：读盘未完成时
     * 编辑器还是空的，若把空文本当快照写盘，就会覆盖磁盘上的旧内容，并随后触发一次
     * 可能为空的云端上传。系统恢复出文本（`editorTouched == true`）不受影响。
     */
    private fun shouldPersist(): Boolean = !loadFailed && (loadCompleted || editorTouched)

    /**
     * 窗口失去焦点（Home / 多任务键 / 切到其他应用 / 下拉通知栏等）即保存。
     * 比 onUserLeaveHint 更早触发，写盘与（失败时的）提示都发生在应用窗口退场之前，
     * 不会被后台限制吞掉。应用内跳转（设置页）与旋转已用标志排除。
     * v7.7 起保存成功不再弹 toast。
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            savedOnLeave = false
        } else if (shouldSaveOnLeave()) {
            saveOnLeave(SaveReason.LEAVE_FOCUS)
        }
    }

    /**
     * Home / 多任务键按下时回调（兜底触发，通常已被 [onWindowFocusChanged] 覆盖）。
     * 注意：应用内 startActivity（如打开设置页）也会回调此方法，已用 openingSettings 排除。
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (shouldSaveOnLeave()) {
            saveOnLeave(SaveReason.LEAVE_HINT)
        }
    }

    private fun shouldSaveOnLeave(): Boolean =
        !openingSettings && !isChangingConfigurations && !exitingByBack &&
            !notificationPromptActive && shouldPersist() && !savedOnLeave

    /**
     * 失焦保存。写盘走应用级作用域（[ContentStore.saveScope]），**不阻塞主线程**
     * ——旧实现在此用 `runBlocking` 同步写盘，内容大时会把 UI 线程按住几百毫秒以上。
     *
     * [reason] 只用于日志：Home 键走 [onUserLeaveHint]（比 [onWindowFocusChanged] 更早），
     * 两者时序不同，出问题时要能分清是哪一条先到的。
     */
    private fun saveOnLeave(reason: SaveReason) {
        savedOnLeave = true
        saveContent(
            notifyFailure = true,
            syncTrigger = SyncTrigger.CLOSE_EDITOR,
            reason = reason
        )
    }

    /**
     * 保存时机：仅在退出 / 返回 / 切后台（onStop）时执行，不做编辑自动保存。
     * - 返回键退出：由 [installBackHandler] 处理（保存 → 收尾 → finish）
     * - 失焦（Home/多任务键等）：已在 [onWindowFocusChanged] / [onUserLeaveHint] 处理
     * - 最近任务滑动移除：此处兜底静默保存
     * - 应用内跳转（设置页）/ 旋转：静默保存
     * v7.7 起保存成功不再弹 toast，只有写盘失败才提示（避免内容丢失无感知）。
     *
     * v7.8：**只要是保存，就一定触发一次自动上传**（[SyncTrigger.CLOSE_EDITOR]）——
     * 包括应用内跳设置页与旋转这两种「静默保存」。v8.1.0 起不再有任何节流：
     * 每次保存都立刻尝试，「要不要真的发请求」只由内容哈希决定；
     * 反复保存（例如旋转 + onStop）由 SyncManager 的单飞合并进正在执行的那一趟，绝不并发 PUT。
     */
    override fun onStop() {
        super.onStop()
        if (!exitingByBack && !notificationPromptActive && !savedOnLeave && shouldPersist()) {
            val leavingApp = !openingSettings && !isChangingConfigurations
            saveContent(
                notifyFailure = leavingApp,
                syncTrigger = SyncTrigger.CLOSE_EDITOR,
                reason = SaveReason.STOP
            )
        }
    }

    override fun onResume() {
        super.onResume()
        openingSettings = false
        savedOnLeave = false
        // 从系统权限弹窗/设置页回来：权限流程结束。等待权限回调时不清，避免回调前
        // 系统弹窗关闭的瞬间被当成「用户离开」而触发一次保存。
        if (!awaitingNotificationPermission) notificationPromptActive = false
        applyEditorAppearance()
    }

    /**
     * 消费系统栏、刘海与输入法 insets，把内容避开状态栏/导航栏/键盘（targetSdk 35 边到边必需）。
     *
     * v7.7.1 修复：顶部系统栏那一条的高度**由独立的占位视图承担**
     * （`status_bar_spacer`，见 activity_main.xml），**绝不再加到导航栏自己的 padding 上**。
     *
     * v7.7 的实现把 `bars.top` 当作 Toolbar 的 paddingTop，而 Toolbar 的高度是固定的
     * `?attr/actionBarSize`（56dp）。在顶部系统栏很高的设备上（由用户截图反推，
     * 该机 `systemBars() ∪ displayCutout()` 的 top ≈ 53dp），导航栏内容只剩约 3dp 可用高度：
     * AppCompat 的 `Toolbar.onLayout` 在空间不足时会把标题**贴底**放置（`space = height
     * - paddingTop - paddingBottom`），于是标题被裁成底部一条几个像素高的缝
     * （用户截图里那排「字母上半部分」的小白点），4 个按钮则完全不可见。
     * 现在导航栏自身高度恒定，insets 只能加高它上方那条占位视图，
     * 内容区永远是完整的一条导航栏 —— 与系统栏高度无关。
     *
     * 输入法部分（v7.1）：targetSdk 35 + enableEdgeToEdge() 之后，窗口不再为键盘让位
     * （adjustResize 不再自动生效），必须自己把内容顶到键盘之上，否则聚焦的编辑区会被键盘永久挡住。
     */
    private fun applySystemBarInsets(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // API 30 以下 ime() 由 systemWindowInsets 推导（含导航栏高度），取 max 避免重复叠加
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            applyStatusBarStrip(bars.top)
            view.updatePadding(
                left = bars.left,
                right = bars.right,
                bottom = maxOf(bars.bottom, imeBottom)
            )
            keepEditorFocusedWhileImeVisible(insets)
            WindowInsetsCompat.CONSUMED
        }
    }

    /**
     * 把「顶部系统栏那一条」的高度交给占位视图（颜色与导航栏相同，视觉上连成一条）。
     *
     * 幂等：insets 会在键盘弹出/收起、旋转、分屏等时机反复分发，高度没变就不动
     * LayoutParams —— 否则每次回调都会触发一次布局，白白浪费一帧。
     */
    private fun applyStatusBarStrip(heightPx: Int) {
        val strip = binding.statusBarSpacer
        val params = strip.layoutParams
        if (params.height == heightPx) return
        params.height = heightPx
        strip.layoutParams = params
    }

    /**
     * 输入法可见时把焦点维持在编辑器上。
     *
     * 实测（CI 的 API 34 模拟器，见 docs/reports/V7.1_RELEASE_REPORT.md）：输入法首帧可见时，焦点偶尔会从
     * 编辑器上脱落 —— Activity 仍有窗口焦点，但没有任何 View 持有焦点，此时光标不闪烁、
     * 按键无处可去，而这恰好发生在「自动弹出输入法」这条新路径上。
     * 编辑区是唯一的可输入控件（顶部导航栏的按钮在触摸模式下不可聚焦），
     * 因此这里幂等地把焦点拉回编辑器，让「打开即输入」在任何时序下都成立。
     */
    private fun keepEditorFocusedWhileImeVisible(insets: WindowInsetsCompat) {
        if (!insets.isVisible(WindowInsetsCompat.Type.ime())) return
        if (!binding.editor.isEnabled || binding.editor.hasFocus()) return
        binding.editor.requestFocus()
    }

    /**
     * 主动请求弹出输入法（调用前编辑器必须已解禁并已获得焦点）。
     *
     * 为什么不只用 Manifest 的 `windowSoftInputMode="stateVisible"`：
     * 编辑器在异步读盘完成前是 disabled 的（防止用户输入被磁盘旧内容覆盖），
     * 而禁用的 View 拿不到焦点，系统也就不会为它弹出输入法。
     * 因此只能在读盘完成、编辑器解禁之后主动请求。
     *
     * 为什么用 WindowInsetsControllerCompat#show(ime()) 而不是
     * InputMethodManager.showSoftInput()：官方文档明确指出后者在 Activity 启动阶段
     * 常被系统忽略（窗口尚未聚焦时编辑器不被视为已连上输入法），
     * 而前者「guaranteed to be scheduled after the window is focused」——
     * AOSP 里 ImeInsetsSourceConsumer 会先把请求记入 requested-visible 类型，
     * 并在窗口获得焦点（onWindowFocusGained）时补上，所以此刻窗口还没聚焦也不会丢请求。
     */
    private fun requestImeShow() {
        if (isFinishing || isDestroyed) return
        val controller: WindowInsetsControllerCompat? =
            WindowCompat.getInsetsController(window, binding.editor)
        if (controller != null) {
            imeRequestCount++
            controller.show(WindowInsetsCompat.Type.ime())
        }
    }

    /**
     * 按当前系统浅色/深色模式应用用户自定义的编辑器背景色、文字色与字号。
     * 每次回到前台（含从设置页返回、深色模式重建后）都会重新应用。
     *
     * v8.8.0：字号改读 [EditorSettings.fontSp]，不再与桌面小组件共用
     * [WidgetSettings.fontSp]；设置页可以分别调整两者。用 sp，仍跟随系统字体缩放。
     * 背景允许 RGBA 半透明；全透明（alpha=0）时透出窗口底色。
     *
     * v8.3.0 起顶部导航栏（连同状态栏那条占位条）也在这一步一起上色，见 [applyTopBarColors]。
     */
    private fun applyEditorAppearance() {
        val night = isNightMode()
        val bg = EditorSettings.bg(this, night)
        val text = EditorSettings.textColor(this, night)
        binding.editor.setTextColor(text)
        binding.editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, EditorSettings.fontSp(this))
        // alpha=0 时 color 本身就能表示「完全透明」，不需要再和 Color.TRANSPARENT 比较。
        binding.editorScroll.setBackgroundColor(bg)
        // 提示文字用文字色半透明，保证任意配色下都清晰可见
        binding.editor.setHintTextColor(
            Color.argb(128, Color.red(text), Color.green(text), Color.blue(text))
        )
        applyTopBarColors()
    }

    /**
     * v8.3.0：顶部导航栏与编辑区**同色**（用户要求：原来固定在顶部的紫色要跟编辑器一个颜色，
     * 且浅色 / 深色模式各用各的那一组）。
     *
     * 底色取 [EditorSettings] 里**当前模式**的那一组，因此深色模式切换后（本 Activity 会
     * 保存内容再 recreate）重新走到这里，顶栏与编辑区是一起变的，不会只变一半。
     * 「无背景」时编辑区透出的是**窗口底色**，所以这里解析同一个来源 `android:colorBackground`，
     * 两者仍然一致。
     *
     * 标题色与图标 tint 都必须取**编辑器的文字色**，不能像以前那样写死白色：
     * 底色现在就是用户的编辑器配色，浅色底下白字 / 白图标会直接消失。
     * 用编辑器那一对「背景 + 文字」色最不容易出错 —— 用户在设置页选色时，
     * 这对颜色本来就是按"能看清"挑的。
     */
    private fun applyTopBarColors() {
        val night = isNightMode()
        val barBg = topBarBackgroundColor(night)
        val barText = EditorSettings.textColor(this, night)
        binding.toolbar.setBackgroundColor(barBg)
        binding.statusBarSpacer.setBackgroundColor(barBg)
        binding.toolbar.setTitleTextColor(barText)
        for (index in 0 until binding.toolbar.menu.size()) {
            val icon = binding.toolbar.menu.getItem(index).icon ?: continue
            DrawableCompat.setTint(icon, barText)
        }
        // 状态栏图标（时间 / 电量）的明暗也必须跟着底色走：底色深就要浅色图标。
        // enableEdgeToEdge() 是按**主题**（浅色/深色 AppCompat 主题）决定的，
        // 而"无背景 + 自定义深色编辑器配色"这类组合下二者可能不一致，所以这里以实际底色为准。
        WindowCompat.getInsetsController(window, binding.root)?.isAppearanceLightStatusBars =
            ColorUtils.calculateLuminance(barBg) > 0.5
    }

    /**
     * 顶栏底色 = 编辑区在该模式下的背景色；全透明时取窗口底色，
     * 半透明时先按窗口底色预合成。编辑区透出来的正是窗口底色，
     * 因此顶栏与编辑区看起来仍然是同一块颜色。
     */
    private fun topBarBackgroundColor(night: Boolean): Int {
        val windowBg = windowBackgroundColor(night)
        val editorBg = EditorSettings.bg(this, night)
        return EditorSettings.compositeOver(editorBg, windowBg)
    }

    /** 当前主题的窗口底色（`android:colorBackground`），解析失败时按明暗模式兜底。 */
    private fun windowBackgroundColor(night: Boolean): Int {
        val value = TypedValue()
        if (theme.resolveAttribute(android.R.attr.colorBackground, value, true)) return value.data
        return if (night) Color.BLACK else Color.WHITE
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /**
     * 深色模式切换（系统设置变更）：本 Activity 在 Manifest 中声明了
     * configChanges="uiMode"，系统不会自动重建，而是回调本方法。
     * 这里先触发一次自动保存，再重建 Activity 以应用新的浅色/深色主题。
     *
     * v8.3.0：切换的**当场**先把编辑器与顶栏配色换成新模式那一组，再走保存 + 重建。
     * 重建要等一次磁盘写入完成（毫秒级，但不是零），那段时间窗口底色已经是深色了，
     * 顶栏却还停在浅色那一组 —— 用户会看到"切了一半"的一帧。
     * 先上色就消除了这一帧；重建后 onResume 还会再上一次色，幂等。
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nightMode = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (nightMode != lastNightMode) {
            lastNightMode = nightMode
            applyEditorAppearance()
            handleNightModeSwitch()
        }
    }

    /**
     * 深色模式切换时的自动保存流程（静默保存：
     * 只有写盘失败才提示，成功不弹 toast）：保存完成后重建 Activity 应用新主题。
     *
     * v7.8：这也是一次「保存」，因此同样触发自动上传（v8.1.0 起无节流，
     * 紧接着的旋转 / onStop 保存会被单飞合并掉）。
     *
     * v8.4.0：**保存失败时不重建**（审计）—— 重建会让新 Activity 从磁盘读到旧内容，
     * 等于把用户刚才的编辑丢掉；失败时留在当前界面（提示已弹），下次保存成功后再切换主题。
     */
    private fun handleNightModeSwitch() {
        if (nightSwitchSaving) return
        if (shouldPersist()) {
            nightSwitchSaving = true
            savedOnLeave = true // 重建过程中的 onStop 不再重复保存
            saveContent(
                notifyFailure = true,
                syncTrigger = SyncTrigger.CLOSE_EDITOR,
                reason = SaveReason.NIGHT_MODE
            ) { ok ->
                nightSwitchSaving = false
                if (ok) {
                    if (!isFinishing && !isDestroyed) {
                        recreate()
                    }
                } else {
                    Log.w(TAG, "深色模式切换前的保存失败：取消重建，内容留在编辑页")
                }
            }
        } else {
            recreate()
        }
    }

    /**
     * v8.0.1：这次保存是**哪条退出路径**触发的。
     *
     * 只用于日志与落盘诊断 —— 之前所有路径都打同一句话，
     * 「偶尔保存了却没传上去」在用户手机上到底是哪一路（返回键 / Home / 多任务 /
     * 最近任务滑掉 / 息屏）根本分不出来，而这几条的时序差别恰恰是问题的核心。
     */
    private enum class SaveReason(val token: String) {
        BACK("back"),
        LEAVE_FOCUS("leave-focus"),
        LEAVE_HINT("leave-hint"),
        STOP("onStop"),
        SETTINGS("settings"),
        NIGHT_MODE("night-mode"),
        MANUAL("manual"),
        OTHER("other")
    }

    /**
     * 原子写入保存：
     * 1. 运行在独立于 Activity 生命周期的应用级作用域，Activity 销毁也不影响写盘
     * 2. updateData 挂起直到内容真正写盘（fsync + 原子重命名）成功后返回
     * 3. 写盘结果确认后，才刷新桌面小组件、按需提示失败、按需触发同步
     * 4. 失败时清除 savedOnLeave，让后续 onStop 有机会重试（旧实现失败后不再重试）
     *
     * v8.4.0（审计）：
     *  - 读盘失败（[loadFailed]）时**直接拒绝保存**——这是"不用空内容覆盖磁盘"的最后一道闸门，
     *    覆盖所有保存入口（包括顶部的「立即上传」，它不经过 [shouldPersist]）；
     *  - 内容尚未就绪（`!loadCompleted && !editorTouched`，v8.5.3）时同样拒绝保存：
     *    读盘还没回来时编辑器是空的，把空文本当快照写盘会覆盖磁盘内容并触发一次
     *    可能为空的云端上传；系统恢复出文本（`editorTouched == true`）不受影响；
     *  - 写盘失败不再一律收尾：`onDone(ok)` 把结果交给调用方，返回键/深色模式据此决定
     *    是否销毁或重建界面（失败时保留用户内容）；
     *  - 保存作用域是单线程的（见 [ContentStore.saveScope]），两次并发保存不会乱序落盘。
     *
     * @param notifyFailure 写盘**失败**时是否提示。v7.7 起保存成功不再弹「已保存」toast
     *   （用户要求删除全部保存成功提示），失败仍然提示 —— 那是可能丢内容的信号。
     *   提示只在 Activity 仍处于 STARTED 时弹；保存期间按 Home 后不往后台补弹。
     *   v8.5.3 起「内容还在加载」的拒绝也走这个开关（顶部「立即上传」会看到提示；
     *   返回键 / 失焦 / onStop 等入口本来就过 [shouldPersist]，不会走到这里）。
     * @param syncTrigger 写盘成功后要触发的一次 WebDAV 同步，null = 不触发。
     *   v7.8：**每一条保存路径都传 [SyncTrigger.CLOSE_EDITOR]**（旋转 / 深色模式 / 跳设置页
     *   这些静默保存也一样）——「任何保存操作都触发自动上传」，密集保存由 SyncManager
     *   的单飞合并（一趟上传吸收它开始前登记的所有保存）。
     *   MANUAL 只用于顶部「立即上传」按钮（永不参与合并）。
     * @param reason 只用于日志/诊断的路径标记，见 [SaveReason]。
     * @param onDone 保存结束回调，参数 = 是否真的持久化成功（读盘失败时会是 false）。
     */
    private fun saveContent(
        notifyFailure: Boolean,
        syncTrigger: SyncTrigger? = null,
        reason: SaveReason = SaveReason.OTHER,
        onDone: (Boolean) -> Unit = {}
    ) {
        // 读盘失败时绝不能写盘：编辑器里的内容不代表磁盘内容，写下去就是覆盖丢失
        if (loadFailed) {
            Log.w(TAG, "磁盘内容读取失败，本次保存被拒绝（防止覆盖磁盘内容）：reason=${reason.token}")
            if (notifyFailure) toast(getString(R.string.editor_load_failed))
            onDone(false)
            return
        }
        // v8.5.3：内容还没就绪（读盘未完成、用户也没输入过）时拒绝一切保存。
        // 返回键 / 失焦 / onStop / 深色模式本来就先过 shouldPersist，走不到这里；
        // 这道闸门专门兜住不经过 shouldPersist 的「立即上传」——否则它会拿空编辑器
        // 内容覆盖磁盘，并随后触发一次（可能为空的）上传。
        if (!loadCompleted && !editorTouched) {
            Log.w(TAG, "内容尚未就绪（读盘未完成），本次保存被拒绝：reason=${reason.token}")
            if (notifyFailure) toast(getString(R.string.editor_still_loading))
            onDone(false)
            return
        }
        val text = binding.editor.text.toString()
        val appContext = applicationContext
        // 在主线程按用户操作发生的顺序取号：即使两次保存的协程乱序执行，
        // 磁盘上也只会保留序号最大的那份快照（见 ContentStore.write 的 sequence 参数）
        val sequence = ContentStore.nextSaveSequence()
        // v8.8.5：除了立即刷新，还给系统排一次 8 秒后的兜底刷新。
        // 用户日志显示 8.8.4 的立即刷新已经提交到 AppWidgetServiceImpl，但刚更新完应用 /
        // 桌面宿主尚未稳定时，桌面可能没有把这次 RemoteViews 应用出来；等宿主恢复后
        // 不会自动重发。JobScheduler 的一次性任务由系统持有，进程退出/被冻结也会在
        // 约 8 秒后重新读取磁盘内容并 updateAppWidget，避免一直等到下一次退出。
        // 固定 id，重复保存只替换同一个任务；立即刷新成功时它只是再提交一次相同内容。
        WidgetRefreshJobService.schedule(appContext)
        ContentStore.saveScope.launch {
            val ok = ContentStore.write(text, sequence)
            // v7.9：写盘成功就**先**把「这次改动还没传上去」记到系统里（一次性持久化重试任务）。
            // 放在触发上传之前是有意的：接下来的触发有可能根本没跑起来 —— 前台服务被系统
            // 静默拒绝、进程立刻被冻结/回收 —— 那种情况下如果没有这一步，就没有任何东西
            // 记得"还欠一次上传"。
            // 上传成功后 SyncManager 会撤销它；内容没变时它醒来也一个请求都不发。
            if (ok && syncTrigger != null) SyncRetry.schedule(appContext)

            // ------------------------------------------------------------------
            // v8.0.1（第 1 步③）：启动前台服务必须留在这段 IO 代码里，**不要跨主线程跳转**。
            //
            // Android 对「后台启动前台服务」的限制有一条豁免：应用从**用户可见状态**
            // （Activity）转入后台。这条豁免**是有时间窗的**，而窗口从离开可见状态就开始流逝。
            // 旧实现把 request() 放在 `withContext(Dispatchers.Main)` **之后**，
            // 等于把豁免窗口先花在"排队等主线程"上 —— 退出瞬间主线程正在忙着销毁界面，
            // 这个队可能排得很久，等真正去 startForegroundService 时窗口已经关了。
            //
            // 现在：写盘 → 排兜底任务 → **立刻**请求前台服务，全部在 IO 线程上顺序完成；
            // 真正需要主线程的东西（Toast、finish()）留在下面的 withContext 里。
            // ------------------------------------------------------------------
            val startedSync = if (ok && syncTrigger != null) {
                SyncLauncher.request(appContext, syncTrigger)
            } else {
                false
            }
            Log.i(
                TAG,
                "保存完成：reason=${reason.token} seq=$sequence 写盘=$ok trigger=$syncTrigger " +
                    "已启动同步=$startedSync len=${text.length} hash=${text.hashCode()}"
            )
            // 无论成功与否都刷新小组件（失败时小组件继续显示磁盘上的旧内容，保持一致）。
            // v8.8.4：这里**必须等待刷新完成**再回主线程调用 onDone / finish。
            // 进程一旦成为 cached，系统可以在任意时刻冻结或回收它，Android 13+ 起还可能
            // 几乎不给执行时间（官方《Processes and app lifecycle》：cached process 会被系统
            // 随时杀死，应用在 cached 状态应停止一切工作）。v8.8.3 的 fire-and-forget 会让
            // 返回键先 finish()，刷新协程可能来不及提交就被挂起 / 丢掉，桌面只能等下一次
            // 退出才更新。updateWidgets 是 suspend 且在 IO 上执行，这里等待不会阻塞主线程。
            try {
                TextWidgetProvider.updateWidgets(appContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "刷新小组件失败，继续退出流程", e)
            }

            withContext(Dispatchers.Main) {
                if (!ok) {
                    // 写盘失败：允许后续离开时机重试，避免只剩内存里这一份
                    savedOnLeave = false
                }

                // 2026-12-06 审计 C-02 残余：写盘失败提示只给**仍在前台**的页面看。
                // 保存是异步的，期间用户可能已按 Home；此时 Activity 已 STOPPED，再把
                // 一条「保存失败」Toast 塞到后台，用户看不到上下文，失败本身也没有被解决。
                // 内容仍在编辑器里，下次回到前台会随下一次保存重试。
                if (notifyFailure && !ok && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    Toast.makeText(appContext, R.string.save_failed, Toast.LENGTH_SHORT).show()
                }
                onDone(ok)
            }
        }
    }

    /** 与本应用其它页面同款的一句话提示（短、不打扰，只在需要用户知道结果时才弹） */
    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    /** 达到长度上限时提示一次（限流，避免每次按键都弹） */
    private fun notifyTooLong() {
        val now = System.currentTimeMillis()
        if (now - lastTooLongToastAt < 2000L) return
        lastTooLongToastAt = now
        Toast.makeText(
            applicationContext,
            resources.getQuantityString(
                R.plurals.editor_max_length_reached,
                MAX_CONTENT_CHARS,
                MAX_CONTENT_CHARS
            ),
            Toast.LENGTH_SHORT
        ).show()
    }

    companion object {
        /** v8.0.1：保存路径埋点与诊断日志的 TAG（`adb logcat -s MainActivity` 即可看全部退出路径） */
        private const val TAG = "MainActivity"

        /**
         * 编辑器内容上限（字符），见 [maxLengthFilter] 的说明。
         * v8.4.0：100,000 → 10,000（用户决定：以桌面小部件显示为主，用小上限换内存安全；
         * 撤回次数仍然不设上限）。
         */
        const val MAX_CONTENT_CHARS = 10_000
    }
}
