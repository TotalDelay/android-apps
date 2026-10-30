package com.david.radio.data

import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** A server answered, but not with stations (an error code, or a page that is not the directory's data). */
class BadAnswer(message: String) : IOException(message)

/** Every directory server was tried and none gave an answer; [message] is what the screen shows. */
class DirectoryUnavailable(message: String, val noInternet: Boolean) : Exception(message)

/**
 * Which Radio Browser server to ask, in which order, and what to say when none of them answers.
 * Plain logic with no Android in it, so it is unit tested (MirrorsTest).
 *
 * - The server that answered last is asked first next time.
 * - A server that just failed is left for 2 minutes: it is asked only after the others.
 * - The directory's own server list (/json/servers) is merged in, the fixed names stay as the last resort.
 * - The tries stop at a deadline, so a dead directory costs the user seconds, not minutes.
 */
class Mirrors(private val fixed: List<String>, private val clock: () -> Long = System::currentTimeMillis) {
    enum class Kind {
        /** No sign of a network at all: names cannot be looked up anywhere, or the network is unreachable. */
        OFFLINE,
        /** The server or its name is gone, or it answered with an error: the directory's side. */
        SERVER,
    }

    private val order = fixed.distinct().toMutableList()
    private val restUntil = HashMap<String, Long>()
    private var listedAt: Long? = null

    @Synchronized fun hosts(): List<String> = order.toList()

    /** The order to try now: resting servers go last, but are still tried. */
    @Synchronized fun candidates(): List<String> {
        val now = clock()
        val (rest, ready) = order.partition { (restUntil[it] ?: 0) > now }
        return ready + rest.sortedBy { restUntil[it] }
    }

    @Synchronized fun succeeded(host: String) {
        restUntil.remove(host)
        order.remove(host); order.add(0, host)
    }

    @Synchronized fun failed(host: String) { restUntil[host] = clock() + REST_MS }

    /** True when the directory's own server list is worth fetching again. */
    @Synchronized fun wantsList(): Boolean = listedAt.let { it == null || clock() - it > LIST_MS }

    /** The directory's own server list (host names such as de1.api.radio-browser.info). */
    @Synchronized fun listed(names: List<String>) {
        listedAt = clock()
        val urls = names.map { it.trim().trimEnd('.').lowercase() }.filter { it.endsWith(".radio-browser.info") && it.none(Char::isWhitespace) }
            .distinct().map { "https://$it" }
        if (urls.isEmpty()) return
        val first = order.firstOrNull()?.takeIf { (restUntil[it] ?: 0) <= clock() && (it in urls || it == fixed.firstOrNull()) }
        val next = listOfNotNull(first) + urls.filter { it != first } + fixed.filter { it != first && it !in urls }
        order.clear(); order.addAll(next.distinct())
    }

    /**
     * Asks each server in turn until one gives an answer. [attempt] does one request to one server and throws when it fails.
     * Throws [DirectoryUnavailable] with a plain message when every server failed or the deadline passed.
     */
    fun <T> first(deadlineMs: Long, attempt: (host: String) -> T): T {
        val end = clock() + deadlineMs
        val failures = ArrayList<Pair<String, Throwable>>()
        val list = candidates()
        for (h in list) {
            if (failures.isNotEmpty() && clock() >= end) break
            try {
                val r = attempt(h)
                succeeded(h)
                return r
            } catch (e: Exception) {
                if (e is InterruptedException || e is kotlinx.coroutines.CancellationException) throw e
                failed(h); failures += h to e
            }
        }
        throw unavailable(failures, list.size)
    }

    companion object {
        const val REST_MS = 2 * 60_000L
        const val LIST_MS = 6 * 3600_000L

        fun kind(e: Throwable): Kind = when {
            e is NameNotFound -> Kind.SERVER
            e is UnknownHostException -> Kind.OFFLINE
            e is NoRouteToHostException -> Kind.OFFLINE
            e is ConnectException && (e.message ?: "").contains("unreachable", ignoreCase = true) -> Kind.OFFLINE
            e.cause?.let { it is NoRouteToHostException || (it.message ?: "").contains("ENETUNREACH") } == true -> Kind.OFFLINE
            else -> Kind.SERVER
        }

        /** Short words for one failure, for the end of the message. */
        fun reason(e: Throwable): String = when {
            e is BadAnswer -> e.message ?: "a bad answer"
            e is NameNotFound -> "server name no longer exists"
            e is UnknownHostException -> "name lookup failed"
            e is SocketTimeoutException -> "no answer in time"
            e is SSLException || e is EOFException || (e.message ?: "").contains("reset", ignoreCase = true) -> "connection dropped"
            e is ConnectException -> "connection refused"
            else -> e.message?.take(60) ?: e.javaClass.simpleName
        }

        fun unavailable(failures: List<Pair<String, Throwable>>, total: Int): DirectoryUnavailable {
            val offline = failures.isNotEmpty() && failures.all { kind(it.second) == Kind.OFFLINE }
            if (offline) return DirectoryUnavailable("No internet connection. Check Wi-Fi or mobile data and try again.", true)
            val why = failures.map { reason(it.second) }.distinct().take(3).joinToString(", ")
            val tried = if (failures.size < total) "${failures.size} of its $total servers" else "all ${failures.size} of its servers"
            return DirectoryUnavailable("The station directory (radio-browser.info) is not working right now: $tried failed ($why). " +
                "Your internet works; try again in a while.", false)
        }
    }
}
