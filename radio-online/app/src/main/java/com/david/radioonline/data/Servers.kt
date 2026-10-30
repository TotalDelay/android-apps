package com.david.radioonline.data

/**
 * Tries the directory's servers one after another until one answers.
 * The server that answered last is tried first next time.
 */
class Servers(
    private val hosts: List<String> = DEFAULT_HOSTS,
    private val fetch: (host: String, pathAndQuery: String) -> String,
) {
    @Volatile var lastGood: String? = null
        private set

    fun get(pathAndQuery: String): String {
        val order = listOfNotNull(lastGood) + hosts.filter { it != lastGood }
        var last: Exception? = null
        for (h in order) {
            try {
                val body = fetch(h, pathAndQuery)
                val t = body.trimStart()
                if (!(t.startsWith("[") || t.startsWith("{"))) throw IllegalStateException("not station data")
                lastGood = h
                return body
            } catch (e: Exception) {
                last = e
            }
        }
        throw NoServerException(last)
    }

    class NoServerException(cause: Exception?) : Exception("No directory server answered", cause)

    companion object {
        val DEFAULT_HOSTS = listOf("all", "de1", "de2", "at1", "fi1", "nl1").map { "$it.api.radio-browser.info" }
    }
}
