package com.neonnav.net

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpException(val code: Int, val body: String) : IOException("HTTP $code")

/** Cliente HTTP mínimo (sin dependencias). Llamar siempre fuera del hilo principal. */
object Http {
    private const val USER_AGENT = "NeonNav/1.0 (Android; personal use)"

    fun get(url: String, timeoutMs: Int = 12_000): String = request(url, "GET", null, timeoutMs)

    fun postJson(url: String, body: String, timeoutMs: Int = 20_000): String = request(url, "POST", body, timeoutMs)

    private fun request(url: String, method: String, body: String?, timeoutMs: Int): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Accept-Language", "es")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw HttpException(code, text)
            return text
        } finally {
            conn.disconnect()
        }
    }
}
