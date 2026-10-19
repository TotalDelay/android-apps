package com.david.roomlight.remote

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One HTTP request as the PC sends it. Header names are kept in lower case. */
class HttpRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    companion object {
        const val MAX_LINE = 4096
        const val MAX_HEADERS = 50
        const val MAX_BODY = 8192

        /**
         * Reads one request from [input]. Throws [BadRequest] when it is not a valid
         * HTTP request, IOException when the connection ends early.
         */
        fun read(input: InputStream): HttpRequest {
            val requestLine = readLine(input) ?: throw IOException("connection closed")
            val parts = requestLine.split(' ').filter { it.isNotEmpty() }
            if (parts.size != 3 || !parts[2].startsWith("HTTP/")) throw BadRequest("bad request line")
            val method = parts[0].uppercase()
            // Query strings are not used by the contract: ignored.
            val path = parts[1].substringBefore('?').let { if (it.length > 1) it.trimEnd('/') else it }

            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: throw IOException("connection closed in headers")
                if (line.isEmpty()) break
                if (headers.size >= MAX_HEADERS) throw BadRequest("too many headers")
                val colon = line.indexOf(':')
                if (colon <= 0) throw BadRequest("bad header")
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }

            if (headers["transfer-encoding"] != null) throw BadRequest("chunked bodies are not supported")
            val length = headers["content-length"]?.let {
                it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: throw BadRequest("bad content-length")
            } ?: 0
            if (length > MAX_BODY) throw BadRequest("body too large")
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n < 0) throw IOException("connection closed in body")
                read += n
            }
            return HttpRequest(method, path, headers, String(body, Charsets.UTF_8))
        }

        /** One line ending in CRLF (or LF), without the line end. Null at end of stream before any byte. */
        private fun readLine(input: InputStream): String? {
            val buf = ByteArrayOutputStream()
            while (true) {
                val c = input.read()
                if (c < 0) {
                    if (buf.size() == 0) return null
                    throw IOException("connection closed mid-line")
                }
                if (c == '\n'.code) break
                if (buf.size() >= MAX_LINE) throw BadRequest("line too long")
                buf.write(c)
            }
            return buf.toString(Charsets.UTF_8.name()).removeSuffix("\r")
        }
    }
}

class BadRequest(message: String) : Exception(message)

/** A JSON response. */
class HttpResponse(val status: Int, val json: String) {

    fun write(out: OutputStream) {
        val body = json.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status ${reason(status)}\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    companion object {
        fun reason(status: Int) = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "Error"
        }
    }
}
