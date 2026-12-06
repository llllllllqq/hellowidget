package moe.hellowidget.sync

import android.content.Context
import moe.hellowidget.prefs

/**
 * WebDAV 同步的全部持久化状态（沿用应用已有的 `hello_prefs`）。
 *
 * 安全说明：WebDAV 口令以明文存进应用私有 SharedPreferences。这是刻意的取舍 ——
 *  - v8.2.0 起该 prefs 文件**会随系统云备份 / 换机迁移一起离机**：备份规则
 *    （`res/xml/backup_rules.xml`、`res/xml/data_extraction_rules.xml`）显式 include 了
 *    `sharedpref` 域，这是"换机不丢配置"的直接代价，界面已写明（口令是明文，建议用应用专用密码）。
 *    **别再在这里写"已被排除在备份之外"** —— v8.2.0 之前确实如此，之后正好相反；
 *  - 在未 root 的设备上，应用私有目录其他应用读不到；真正的威胁模型（拿到已解锁设备的人）
 *    下，本机加密密钥同样在设备里，边际收益很小；
 *  - 界面明确建议使用 WebDAV 侧的「应用专用密码」，让这份凭据可以随时单独吊销。
 *
 * ## v7.5：只剩「本地状态」
 * 因为同步是纯单向上传（不读云端、不比对、无冲突），这里不再保存云端的任何元数据
 * （ETag / 修改时间 / 大小）与冲突状态，只保留：配置、上次成功上传的内容哈希、结果与时间。
 *
 * 除 URL / 文件名校验（在 [SyncConfigValidator]）外，本文件只做读写，不含业务判断。
 */
object SyncSettings {

    const val KEY_ENABLED = "sync_enabled"
    const val KEY_BASE_URL = "sync_base_url"
    const val KEY_FILE_NAME = "sync_file_name"
    const val KEY_USERNAME = "sync_username"
    const val KEY_PASSWORD = "sync_password"
    const val KEY_TLS_PIN = "sync_tls_pin_sha256"
    const val KEY_TLS_PENDING_PIN = "sync_tls_pending_pin"

    const val KEY_LAST_RESULT = "sync_last_result"
    const val KEY_LAST_ERROR = "sync_last_error"
    const val KEY_LAST_ERROR_DETAIL = "sync_last_error_detail"
    const val KEY_LAST_SERVER_CONTACT_AT = "sync_last_server_contact_at"
    const val KEY_LAST_SUCCESS_AT = "sync_last_success_at"
    const val KEY_LAST_UPLOADED_HASH = "sync_last_uploaded_hash"
    const val KEY_LAST_UPLOADED_TS = "sync_last_uploaded_ts"
    const val KEY_LAST_UPLOADED_DESTINATION = "sync_last_uploaded_destination"
    const val KEY_RETRY_ATTEMPTS = "sync_retry_attempts"
    const val KEY_NEXT_RETRY_AT = "sync_next_retry_at"

    /**
     * v8.0.1（D3）：上一次「成功」到底是**真的传上去了**，还是「本地没改动、一个请求都没发」。
     *
     * 这两件事都会写 [KEY_LAST_RESULT] = success，于是设置页那句「上次同步成功」**无法**证明
     * 内容到了云端 —— 实测排查时正是它造成了一次误判。落盘这个标志后，
     * 页面才能明确区分「上次已上传」与「上次无改动、无需上传」。
     */
    const val KEY_LAST_SUCCESS_UPLOADED = "sync_last_success_uploaded"

    /**
     * v8.0.1：「最后一次自动上传是怎么启动的」的原始证据。
     *
     * 存成一段 ASCII token（例如 `fgs-rejected:ForegroundServiceStartNotAllowedException`
     * 或 `fgs-foreground:shortService`），与 logcat 里的措辞完全一致 ——
     * 这样用户不用抓日志，在同步设置页拍一张截图就能说清"是没启动、还是启动了没传上去"。
     */
    const val KEY_LAUNCH_NOTE = "sync_last_launch_note"
    const val KEY_LAUNCH_NOTE_AT = "sync_last_launch_note_at"

    const val DEFAULT_FILE_NAME = "note.txt"

    /** 状态区展示的失败详情上限；详情在进入这里之前已经 sanitize。 */
    private const val MAX_ERROR_DETAIL_CHARS = 500

    // ------------------------------------------------------------ 基本配置

    fun enabled(context: Context): Boolean = context.prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun baseUrl(context: Context): String = context.prefs.getString(KEY_BASE_URL, "") ?: ""

    fun fileName(context: Context): String =
        context.prefs.getString(KEY_FILE_NAME, DEFAULT_FILE_NAME) ?: DEFAULT_FILE_NAME

    fun username(context: Context): String = context.prefs.getString(KEY_USERNAME, "") ?: ""

    fun password(context: Context): String = context.prefs.getString(KEY_PASSWORD, "") ?: ""

    fun saveConfig(context: Context, config: SyncConfig) {
        // 2026-12-06 审计 C-01：上传基线属于「目标」，不只属于内容。
        // 旧实现只比内容哈希，换目录/文件名后仍会判定“本地无改动”，新目标静默收到零请求。
        // 目标一变就把运行时状态（上次成功哈希/时间、结果、重试预算）清空；同一目标下不变。
        val destinationChanged =
            baseUrl(context) != config.baseUrl || fileName(context) != config.fileName
        if (destinationChanged) resetRuntimeState(context)
        context.prefs.edit()
            .putString(KEY_BASE_URL, config.baseUrl)
            .putString(KEY_FILE_NAME, config.fileName)
            .putString(KEY_USERNAME, config.username)
            .putString(KEY_PASSWORD, config.password)
            .apply()
    }

    /** 当前配置；未配置或配置非法时返回 null（调用方据此跳过同步） */
    fun config(context: Context): SyncConfig? {
        val validation = SyncConfigValidator.validate(
            baseUrlRaw = baseUrl(context),
            fileNameRaw = fileName(context),
            username = username(context),
            password = password(context),
            tlsPinSha256 = tlsPin(context)
        )
        return (validation as? ConfigValidation.Ok)?.config
    }

    // ------------------------------------------------------------ 证书指纹（TOFU）

    fun tlsPin(context: Context): String? =
        context.prefs.getString(KEY_TLS_PIN, null)?.takeIf { it.isNotBlank() }

    fun setTlsPin(context: Context, fingerprint: String?) {
        context.prefs.edit().apply {
            if (fingerprint.isNullOrBlank()) remove(KEY_TLS_PIN) else putString(KEY_TLS_PIN, fingerprint)
        }.apply()
    }

    fun pendingTlsPin(context: Context): String? =
        context.prefs.getString(KEY_TLS_PENDING_PIN, null)?.takeIf { it.isNotBlank() }

    fun setPendingTlsPin(context: Context, fingerprint: String?) {
        context.prefs.edit().apply {
            if (fingerprint.isNullOrBlank()) remove(KEY_TLS_PENDING_PIN)
            else putString(KEY_TLS_PENDING_PIN, fingerprint)
        }.apply()
    }

    // ------------------------------------------------------------ 同步状态

    fun lastResult(context: Context): String =
        context.prefs.getString(KEY_LAST_RESULT, SyncEngine.RESULT_NEVER) ?: SyncEngine.RESULT_NEVER

    fun lastError(context: Context): String = context.prefs.getString(KEY_LAST_ERROR, "") ?: ""

    /** 上一次失败经过 sanitize / 截断的详细原因；空 = 没有可展示的细节。 */
    fun lastErrorDetail(context: Context): String =
        context.prefs.getString(KEY_LAST_ERROR_DETAIL, "") ?: ""

    /**
     * v8.1.0：**最后一次真的访问云端**的时刻（发出过 PUT / MKCOL，或那次尝试以失败告终）。
     *
     * 语义与旧字段（`lastAttemptAt`，已随 1 分钟闸门一起删除）有一处关键区别：
     * **"本地没改动、一个请求都没发"的那次空跑不更新它**。旧字段是闸门的锚点，
     * 每次过闸门就写一次，于是"零请求的空跑"会把下一次真正的上传挡在门外 60 秒 ——
     * 这正是真机日志里那条 156 秒静默期的成因之一。
     *
     * 现在它**不参与任何跳过判断**，纯粹是给人看的证据：把「上次访问云端」与
     * 「上次成功上传」并排看，就能区分"没上传是因为没变化"还是"因为一直失败"。
     */
    fun lastServerContactAt(context: Context): Long =
        context.prefs.getLong(KEY_LAST_SERVER_CONTACT_AT, 0L)

    fun lastSuccessAt(context: Context): Long = context.prefs.getLong(KEY_LAST_SUCCESS_AT, 0L)

    /**
     * 上次成功上传所用的 **unix 毫秒**时间戳（0 = 从未上传过）。
     *
     * v8.4.0 起文件名由这个毫秒值格式化为 `yyyyMMdd_HHmmss_SSS`；不要再按「秒」解释
     * （旧版本曾用秒，升级时没有迁移该字段，但生产代码只把新写入的值当毫秒用）。
     */
    fun lastUploadedTs(context: Context): Long = context.prefs.getLong(KEY_LAST_UPLOADED_TS, 0L)

    /** 上次**成功上传**的内容哈希；null = 本机从未上传过 */
    fun lastUploadedHash(context: Context): String? =
        context.prefs.getString(KEY_LAST_UPLOADED_HASH, null)?.takeIf { it.isNotBlank() }

    /**
     * 上一次成功上传所对应的**目标身份**（`baseUrl + fileName`）。
     *
     * 只存内容哈希不够：用户把目标从 A 换成 B 后，同一份内容仍会被判定“没改动”，
     * B 静默收到零请求（2026-12-06 审计 C-01）。升级前的老数据没有这个键，
     * 因此会被当作“目标未知”，下一次同步保守地重传一次。
     */
    fun lastUploadedDestination(context: Context): String? =
        context.prefs.getString(KEY_LAST_UPLOADED_DESTINATION, null)?.takeIf { it.isNotBlank() }

    /** 目标身份：地址 + 文件名；不含用户名/口令，改凭据不应触发重传。 */
    fun destinationKey(config: SyncConfig): String = config.baseUrl + "\n" + config.fileName

    fun setLastServerContactAt(context: Context, at: Long) {
        context.prefs.edit().putLong(KEY_LAST_SERVER_CONTACT_AT, at).apply()
    }

    /**
     * v8.1.0：本以为下一次自动补传会在什么时候发生（0 = 没有排队中的重试）。
     *
     * `JobInfo` 不暴露绝对截止时刻（只有 `getMinLatencyMillis()` 这种相对量），
     * 所以排任务时自己记一份，同步设置页据此显示「预计 HH:MM:SS 补传」——
     * 排查"任务为什么还没跑"时，这一行比任何日志都直接。
     */
    fun nextRetryAt(context: Context): Long = context.prefs.getLong(KEY_NEXT_RETRY_AT, 0L)

    fun setNextRetryAt(context: Context, at: Long) {
        context.prefs.edit().putLong(KEY_NEXT_RETRY_AT, at).apply()
    }

    /**
     * 本次「还有内容没传上去」已经自动重试过几次。
     * 上限见 [SyncRetry.MAX_ATTEMPTS]：用完就停，不做长期后台驻留 —— 剩下的交给设置页状态行与用户。
     */
    fun retryAttempts(context: Context): Int = context.prefs.getInt(KEY_RETRY_ATTEMPTS, 0)

    fun setRetryAttempts(context: Context, attempts: Int) {
        context.prefs.edit().putInt(KEY_RETRY_ATTEMPTS, attempts).apply()
    }

    /**
     * 上一次自动上传**是怎么启动的**（或为什么没能启动）。
     *
     * 每次同步启动时覆盖写，空串 = 还没有过记录。
     * 只在启动通道上调用，不参与任何业务判断 —— 它纯粹是给人看的证据。
     */
    fun launchNote(context: Context): String =
        context.prefs.getString(KEY_LAUNCH_NOTE, "") ?: ""

    fun launchNoteAt(context: Context): Long = context.prefs.getLong(KEY_LAUNCH_NOTE_AT, 0L)

    fun setLaunchNote(context: Context, note: String) {
        context.prefs.edit()
            .putString(KEY_LAUNCH_NOTE, note)
            .putLong(KEY_LAUNCH_NOTE_AT, System.currentTimeMillis())
            .apply()
    }

    /**
     * 记录一次成功。`uploadedHash` 是本次同步结束时本地内容的哈希 ——
     * 它既是下一次「本地有没有变」的基准，也是「确认无需上传」时的基准；
     * `uploadedTs` 是这次实际上传用的 unix 毫秒时间戳（没有上传时传上一次的值）。
     *
     * @param uploaded 这一次是否**真的**发生了上传。`false` = 本地自上次成功后没改动、
     *   一个请求都没发（见 [KEY_LAST_SUCCESS_UPLOADED] 的说明）。
     *   默认 `true`，因为绝大多数调用点是"确实传上去了"。
     */
    fun recordSuccess(
        context: Context,
        uploadedHash: String,
        uploadedTs: Long,
        uploaded: Boolean = true,
        destination: String? = null
    ) {
        val editor = context.prefs.edit()
            .putString(KEY_LAST_RESULT, SyncEngine.RESULT_SUCCESS)
            .putString(KEY_LAST_ERROR, "")
            .remove(KEY_LAST_ERROR_DETAIL)
            .putLong(KEY_LAST_SUCCESS_AT, System.currentTimeMillis())
            .putString(KEY_LAST_UPLOADED_HASH, uploadedHash)
            .putLong(KEY_LAST_UPLOADED_TS, uploadedTs)
            .putBoolean(KEY_LAST_SUCCESS_UPLOADED, uploaded)
        if (destination != null) {
            editor.putString(KEY_LAST_UPLOADED_DESTINATION, destination)
        }
        editor.apply()
    }

    /** 上一次成功是否真的上传了；`null` = 从未成功过（或升级前的老数据） */
    fun lastSuccessUploaded(context: Context): Boolean? =
        if (context.prefs.contains(KEY_LAST_SUCCESS_UPLOADED)) {
            context.prefs.getBoolean(KEY_LAST_SUCCESS_UPLOADED, false)
        } else {
            null
        }

    /**
     * 记录一次失败。`detail` 必须已经过 [moe.hellowidget.sync.SyncManager] 的 sanitize；
     * 这里只做长度截断，避免把超长响应体写进 SharedPreferences 或状态区。
     */
    fun recordFailure(context: Context, error: WebDavError, detail: String? = null) {
        val editor = context.prefs.edit()
            .putString(KEY_LAST_RESULT, SyncEngine.RESULT_FAILED)
            .putString(KEY_LAST_ERROR, error.name)
        val trimmed = detail?.trim()?.take(MAX_ERROR_DETAIL_CHARS).orEmpty()
        if (trimmed.isEmpty()) {
            editor.remove(KEY_LAST_ERROR_DETAIL)
        } else {
            editor.putString(KEY_LAST_ERROR_DETAIL, trimmed)
        }
        editor.apply()
    }

    /** 清空全部云端运行时状态（不动用户填的地址、口令与证书 pin）；目标变化时也走这里。 */
    fun resetRuntimeState(context: Context) {
        context.prefs.edit()
            .remove(KEY_LAST_RESULT)
            .remove(KEY_LAST_ERROR)
            .remove(KEY_LAST_ERROR_DETAIL)
            .remove(KEY_LAST_SERVER_CONTACT_AT)
            .remove(KEY_LAST_SUCCESS_AT)
            .remove(KEY_LAST_UPLOADED_HASH)
            .remove(KEY_LAST_UPLOADED_TS)
            .remove(KEY_LAST_UPLOADED_DESTINATION)
            .remove(KEY_RETRY_ATTEMPTS)
            .remove(KEY_NEXT_RETRY_AT)
            .remove(KEY_LAST_SUCCESS_UPLOADED)
            .remove(KEY_LAUNCH_NOTE)
            .remove(KEY_LAUNCH_NOTE_AT)
            .apply()
    }
}
