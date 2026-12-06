package moe.hellowidget

import android.content.Context
import android.content.SharedPreferences

/**
 * 应用级 SharedPreferences 的唯一入口。
 *
 * 2026-12-06 审计 A-01：旧实现把 `hello_prefs` 的扩展属性放在 `MainActivity.Companion`，
 * 于是存储、同步、设置、小组件等低层模块都要 import 编辑页的伴生对象 —— 形成
 * “低层依赖 UI”的反向耦合。这里只保留文件名与访问器，任何模块（包括测试）都从这里取。
 */
object AppPreferences {
    /** 文件名的唯一来源；`MainActivity` 与测试不再各自写字符串。 */
    const val FILE_NAME = "hello_prefs"

    /** v8.4.0 之前正文曾经存在 SharedPreferences 里的键；只用于迁移，不再写入。 */
    const val KEY_SAVED_TEXT = "saved_text"

    fun of(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
}

/** 兼容测试/旧调用点的文件名别名；生产代码优先用 [AppPreferences.FILE_NAME]。 */
const val APP_PREFS_NAME = AppPreferences.FILE_NAME

/** `hello_prefs` 的扩展访问器；替代旧的 `MainActivity.Companion.prefs`。 */
val Context.prefs: SharedPreferences
    get() = AppPreferences.of(this)
