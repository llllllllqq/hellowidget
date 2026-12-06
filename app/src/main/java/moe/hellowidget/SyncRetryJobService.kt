package moe.hellowidget

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import moe.hellowidget.sync.SyncDiagnostics
import moe.hellowidget.sync.SyncRetry
import moe.hellowidget.sync.SyncSettings

/**
 * v7.9：把「保存之后还有内容没传上去」这件事交给系统的那一条腿。
 *
 * [SyncRetry] 排入的持久化任务最终由系统在这里拉起进程执行一次同步：
 *  - 不显示进度通知；后台补传**失败**时仍会留下一条 HIGH 失败通知（成功则撤掉），
 *    这是 v8.5.6 起「只有失败才提醒」的统一语义；
 *  - 失败只按指数退避重试（退避与"哪些失败才值得重试"都在 [SyncRetry] 里）；
 *  - 与前台服务共用 [moe.hellowidget.sync.SyncManager] 的互斥锁，绝不并发 PUT。
 *
 * `onStartJob` 在主线程被调用，所以真正的同步放在 IO 协程里，并在做完后调用
 * [jobFinished]（`wantsReschedule = true` 表示请系统按退避再排一次）。
 */
class SyncRetryJobService : JobService() {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        // v8.0.1：把「系统到底有没有把这条兜底任务跑起来、是不是以加急身份跑的」记进日志——
        // 这正是排查「保存了却没传上去」时最容易缺的那一环证据。
        val expedited = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.isExpeditedJob
        } else {
            null
        }
        Log.i(TAG, "系统重试任务开始执行（jobId=${params.jobId} expedited=$expedited）")
        SyncDiagnostics.logSnapshot(this, "兜底任务开始")
        // 2026-12-06 审计 C-04 残余：先给这一轮重置预算标志，再启动协程。
        // 若系统在协程真正开始前就回调 onStopJob，计过的那一次不会被 runOnce 再记一遍。
        SyncRetry.prepareJobRun()
        scope.launch {
            val again = try {
                SyncRetry.runOnce(applicationContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 任何意外都按“还值得再试”处理，但必须消耗重试预算；
                // 旧实现直接 again=true，未预期异常可以无限重排（2026-12-06 审计 C-04）。
                Log.w(TAG, "系统重试任务异常", e)
                SyncRetry.recordUnexpectedFailure(applicationContext)
            }
            jobFinished(params, again)
        }
        return true // 还有异步工作在做，做完自己调 jobFinished
    }

    /**
     * 系统因为条件不再满足（例如没网了 / 需要让路给别的任务）停止本任务。
     * 返回 `true` = 请按退避重排：任务存在的唯一理由就是"还有内容没传上去"，
     * 而它只有在成功之后才会被 [SyncRetry.cancel] 撤销。
     * 但重试预算是硬的（见 [SyncRetry.MAX_ATTEMPTS]）：用完之后连重排都不再要，
     * 免得给系统留下一个永远醒来的任务。
     */
    override fun onStopJob(params: JobParameters): Boolean {
        val withinBudget = SyncSettings.retryAttempts(this) < SyncRetry.MAX_ATTEMPTS
        // v8.0.1：stopReason（API 31+）能区分「超时 / 约束不再满足 / 系统抢占」，
        // 是判断"这条腿到底是被什么掐住的"的关键证据。
        val stopReason = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.stopReason
        } else {
            -1
        }
        if (!withinBudget) {
            Log.i(
                TAG,
                "系统重试任务被系统停止（jobId=${params.jobId} stopReason=$stopReason），" +
                    "重试预算已用完，不再重排"
            )
            SyncDiagnostics.logSnapshot(this, "兜底任务被停止")
            return false
        }
        // 2026-12-06 审计 C-04 残余：任务正在执行时，预算由 runOnce 自己记（失败/取消各一次）；
        // onStopJob 只按本轮结果决定是否重排，绝不再记一次，否则两条路径会各记一次。
        // 协程尚未开始（running=false）时，这一轮还没人记账，由这里记。
        if (SyncRetry.running) {
            val reschedule = SyncRetry.runWantsReschedule
            Log.i(
                TAG,
                "系统重试任务被系统停止（jobId=${params.jobId} stopReason=$stopReason），" +
                    "执行中的这一趟自己记账；本轮结果 reschedule=$reschedule"
            )
            SyncDiagnostics.logSnapshot(this, "兜底任务被停止")
            return reschedule
        }
        // 系统在任务执行前叫停（没网 / 让路）也会重排；旧实现不递增预算，
        // 反复停止可以绕过 5 次上限。这里把它算作一次尝试，并更新预计时刻。
        val used = SyncRetry.recordAttemptOnce(this)
        val reschedule = used < SyncRetry.MAX_ATTEMPTS
        Log.i(
            TAG,
            "系统重试任务被系统停止（jobId=${params.jobId} stopReason=$stopReason），" +
                if (reschedule) "已用 $used/${SyncRetry.MAX_ATTEMPTS} 次，按退避重排"
                else "已用 $used/${SyncRetry.MAX_ATTEMPTS} 次，预算用完，不再重排"
        )
        SyncDiagnostics.logSnapshot(this, "兜底任务被停止")
        return reschedule
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        private const val TAG = "SyncRetryJob"
    }
}
