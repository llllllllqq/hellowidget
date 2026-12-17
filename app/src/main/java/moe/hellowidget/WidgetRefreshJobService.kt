package moe.hellowidget

import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.Job

/**
 * v8.8.2：开机/解锁后的一次性延迟补刷。
 *
 * 为什么在 `BOOT_COMPLETED` 与 `AppWidgetProvider.onUpdate` 之外还要这一层：
 * 日志实测 HyperOS 4 / Android 17 在解锁前后会先出现
 * `User 0 must be unlocked for widgets to be available`，随后系统才重新绑定小组件
 * （`Widget id N already bound to ...`）。如果我们的立即刷新正好落在「用户还没解锁 /
 * 桌面宿主尚未恢复」的窗口里，`AppWidgetManager` 的调用会被拒绝或桌面没有 host
 * callbacks，更新就丢了；打开应用后重新保存才会再次触发。这里用一个固定 id 的
 * 一次性 JobScheduler 任务在 8 秒后重试，跨过解锁与桌面恢复窗口。
 *
 * v8.8.5：它同时是保存 / 设置变更后立即刷新的兜底。用户日志（Android 17 / HyperOS 4）
 * 显示 `updateAppWidget` 已经被 `AppWidgetServiceImpl` 接收，但紧接应用更新或退出时
 * 桌面宿主可能没有把 RemoteViews 应用出来，下一次更新才显示；因此保存与设置变更也会
 * 排一次 8 秒后的刷新，固定 id 只保留一个待执行任务。
 *
 * 这不是轮询：任务只执行一次，成功/失败都结束，不设周期、不联网、不持有唤醒锁。
 * 无新权限（任务不带网络/存储约束），也不要求 directBootAware —— 本应用与它的
 * JobService 都使用 credential encrypted storage，系统会在用户解锁后才运行。
 *
 * v8.8.3：`onStartJob` 在主线程回调（官方 JobService 文档明确要求把执行逻辑移到
 * 其他线程，否则会阻塞后续 `onStopJob`），因此这里启动 IO 协程并在完成后
 * `jobFinished`；`onStopJob` 被调用后不再调用 `jobFinished`（官方语义）。
 */
class WidgetRefreshJobService : JobService() {

    private var running: Job? = null

    @Volatile
    private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        Log.i(TAG, "延迟刷新小组件")
        val job = TextWidgetProvider.updateWidgetsAsync(applicationContext)
        running = job
        job.invokeOnCompletion {
            if (!stopped) {
                jobFinished(params, false)
            }
        }
        // 还有异步工作在做：返回 true，由 jobFinished 结束；系统停止时不再调用 jobFinished。
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        running?.cancel()
        running = null
        return false
    }

    companion object {
        private const val TAG = "WidgetRefreshJob"
        @VisibleForTesting
        internal const val JOB_ID = 0x57494447 // "WIDG"，固定 id 保证窗口内只有一个待执行任务
        private const val DELAY_MS = 8_000L

        /**
         * 排一次延迟刷新。重复调用会替换同一个 id 的待执行任务，不会累积。
         * JobScheduler 归系统所有，应用进程被杀后任务仍在；它只在本应用解锁后的
         * 进程里运行，不访问网络。
         */
        fun schedule(context: Context, delayMs: Long = DELAY_MS) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val job = android.app.job.JobInfo.Builder(
                JOB_ID,
                ComponentName(context, WidgetRefreshJobService::class.java)
            )
                .setMinimumLatency(delayMs.coerceAtLeast(0L))
                .setOverrideDeadline((delayMs + 15_000L).coerceAtLeast(15_000L))
                .build()
            try {
                scheduler.schedule(job)
            } catch (e: Exception) {
                // JobScheduler 在某些受限环境可能拒绝排期；不能让它影响立即刷新。
                Log.e(TAG, "排期延迟刷新小组件失败", e)
            }
        }
    }
}
