package au.phev.copilot.core.i18n

import java.util.Locale

/**
 * 全局双语模式枚举（支持简体中文与澳洲英语实时热切换）。
 * 纯 JVM 实现，无 Android SDK 依赖，可直接用于 domain / engine / UI 各层。
 */
enum class AppLanguage(
    val code: String,
    val nativeLabel: String,
    val ttsLocale: Locale
) {
    ZH("zh", "中文", Locale.SIMPLIFIED_CHINESE),
    EN("en", "English", Locale("en", "AU"));

    val isZh: Boolean get() = this == ZH

    fun toggle(): AppLanguage = if (this == ZH) EN else ZH

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: ZH
    }
}
