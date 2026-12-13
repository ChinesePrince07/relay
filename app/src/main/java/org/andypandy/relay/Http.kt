package org.andypandy.relay

import java.net.URL
import javax.net.ssl.HttpsURLConnection

// Tiny HTTPS layer for the Gmail and relay transports. JDK only, so tests can fake [Http].

const val HTTP_TIMEOUT_MS = 20_000

data class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
)

data class HttpResponse(val code: Int, val body: String)

/** Sends one request. Throws IOException when there is no answer at all. */
fun interface Http {
    fun call(request: HttpRequest): HttpResponse
}

/** HttpsURLConnection with 20 s timeouts. Plain http URLs are refused. */
object Https : Http {
    override fun call(request: HttpRequest): HttpResponse {
        val connection = URL(request.url).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = HTTP_TIMEOUT_MS
            connection.readTimeout = HTTP_TIMEOUT_MS
            connection.requestMethod = request.method
            for ((name, value) in request.headers) {
                connection.setRequestProperty(name, value)
            }
            val body = request.body
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            return HttpResponse(code, text)
        } finally {
            connection.disconnect()
        }
    }
}
