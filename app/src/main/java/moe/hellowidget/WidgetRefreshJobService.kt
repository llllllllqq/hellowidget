package moe.hellowidget

import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.UserManager
import android.util.Log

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
 * 这不是轮询：任务只执行一次，成功/失败都结束，不设周期、不联网、不持有唤醒锁。
 * 无新权限（任务不带网络/存储约束），也不要求 directBootAware —— 本应用与它的
 * JobService 都使用 credential encrypted storage，系统会在用户解锁后才运行。
 */
class WidgetRefreshJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        try {
            if (!isUserUnlocked()) {
                // 理论上非 directBootAware 的 JobService 不会在锁屏前被运行；万一 OEM
                // 提前调度，重新排一次，等解锁后再刷新。
                Log.i(TAG, "用户尚未解锁，延后刷新小组件")
                schedule(this, DELAY_MS)
            } else {
                Log.i(TAG, "延迟刷新小组件")
                TextWidgetProvider.updateWidgets(applicationContext)
            }
        } catch (e: Exception) {
            Log.e(TAG, "延迟刷新小组件失败", e)
        } finally {
            jobFinished(params, false)
        }
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    private fun isUserUnlocked(): Boolean {
        val userManager = getSystemService(UserManager::class.java) ?: return true
        return userManager.isUserUnlocked
    }

    companion object {
        private const val TAG = "WidgetRefreshJob"
        private const val JOB_ID = 0x57494447 // "WIDG"，固定 id 保证窗口内只有一个待执行任务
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
