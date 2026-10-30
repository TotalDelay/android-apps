package com.david.radioonline.update

/** What latest.json on the releases page says. */
data class UpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
)

/** Pure helpers, kept free of Android classes so they can be unit tested. */
object UpdateCheck {

    /**
     * Reads latest.json: {"versionCode": int, "versionName": str, "apkUrl": str}.
     * Returns null when the text is not usable (missing field, bad number, not https).
     * A tiny reader on purpose: the file is ours and flat, so no JSON library is needed.
     */
    fun parse(json: String): UpdateInfo? {
        val code = Regex("\"versionCode\"\\s*:\\s*(\\d+)").find(json)
            ?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val name = stringField(json, "versionName") ?: return null
        val url = stringField(json, "apkUrl") ?: return null
        if (code <= 0 || name.isBlank() || !url.startsWith("https://")) return null
        return UpdateInfo(code, name, url)
    }

    /** True only when the published build is newer than the installed one. */
    fun isNewer(info: UpdateInfo?, installedVersionCode: Long): Boolean =
        info != null && info.versionCode > installedVersionCode

    /** At most one automatic check a day. */
    fun isCheckDue(lastCheckMillis: Long, nowMillis: Long): Boolean =
        lastCheckMillis <= 0L || nowMillis < lastCheckMillis ||
            nowMillis - lastCheckMillis >= DAY_MILLIS

    const val DAY_MILLIS = 24L * 60 * 60 * 1000

    private fun stringField(json: String, key: String): String? {
        val m = Regex("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json) ?: return null
        return unescape(m.groupValues[1])
    }

    private fun unescape(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                when (n) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    'u' -> if (i + 5 < s.length) {
                        out.append(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 4
                    }
                    else -> out.append(n) // \" \\ \/
                }
                i += 2
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }
}
