package com.personal.fitcoach.data.coach

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal data class HttpResult(val code: Int, val body: String)

/**
 * Small HTTP call with HttpURLConnection. Throws [IOException] when the network fails.
 * Request and response bodies are not logged.
 */
internal fun httpRequest(
    url: String,
    method: String,
    headers: Map<String, String>,
    body: String?,
    connectTimeoutMs: Int = 15_000,
    readTimeoutMs: Int = 120_000
): HttpResult {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = method
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.useCaches = false
        for ((name, value) in headers) connection.setRequestProperty(name, value)
        if (body != null) {
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        return HttpResult(code, text)
    } finally {
        connection.disconnect()
    }
}
