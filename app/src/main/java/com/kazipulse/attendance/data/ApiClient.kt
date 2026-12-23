package com.kazipulse.attendance.data

import com.kazipulse.attendance.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Failure(val code: String, val message: String) : ApiResult<Nothing>()
}

object ApiClient {
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    /** Normalises a web app URL and rejects insecure http:// except local mock servers in debug builds. */
    fun normalizeBaseUrl(raw: String): String? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        if (!text.startsWith("http://", true) && !text.startsWith("https://", true)) text = "https://$text"
        val uri = try { URI(text) } catch (e: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (uri.userInfo != null || uri.rawQuery != null || uri.fragment != null) return null
        if (scheme == "http") {
            val local = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
            if (!BuildConfig.DEBUG || !local) return null
        } else if (scheme != "https") {
            return null
        }
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val path = (uri.rawPath ?: "").trimEnd('/')
        return "$scheme://$host$port$path"
    }

    suspend fun post(baseUrl: String, payload: JSONObject): ApiResult<JSONObject> = withContext(Dispatchers.IO) {
        try {
            val body = payload.toString().toByteArray(Charsets.UTF_8)
            var current = URI(baseUrl.trim().trimEnd('/'))
            var method = "POST"
            var sendBody: ByteArray? = body
            var lastCode = 0
            for (hop in 0..MAX_REDIRECTS) {
                val connection = (URL(current.toString()).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "KaziPulse-Android/${BuildConfig.VERSION_NAME}")
                    if (sendBody != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setFixedLengthStreamingMode(sendBody.size)
                    }
                }
                try {
                    if (sendBody != null) connection.outputStream.use { it.write(sendBody) }
                    val code = connection.responseCode
                    lastCode = code
                    if (code in 300..399) {
                        val location = connection.getHeaderField("Location")
                            ?: return@withContext ApiResult.Failure("HTTP_$code", "The server redirected without a destination.")
                        current = current.resolve(location.replace(" ", "%20"))
                        if (code == 307 || code == 308) {
                            // Keep method and body.
                        } else {
                            method = "GET"
                            sendBody = null
                        }
                        continue
                    }
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) {
                        return@withContext ApiResult.Failure("HTTP_$code", "The server answered with HTTP $code. Check the web app URL and deployment access.")
                    }
                    val json = try { JSONObject(text) } catch (e: Exception) {
                        return@withContext ApiResult.Failure("BAD_RESPONSE", "The server did not send valid JSON. Check that the web app URL ends with /exec and is deployed to anyone.")
                    }
                    if (!json.optBoolean("ok", false)) {
                        val error = json.optJSONObject("error")
                        return@withContext ApiResult.Failure(
                            error?.optString("code")?.ifBlank { "ERROR" } ?: "ERROR",
                            error?.optString("message")?.ifBlank { "The request failed." } ?: "The request failed."
                        )
                    }
                    return@withContext ApiResult.Success(json)
                } finally {
                    connection.disconnect()
                }
            }
            ApiResult.Failure("HTTP_$lastCode", "Too many redirects from the server.")
        } catch (e: IOException) {
            ApiResult.Failure("NETWORK", "Can't reach the server. Check the internet connection and try again.")
        } catch (e: Exception) {
            ApiResult.Failure("ERROR", "Something went wrong while talking to the server.")
        }
    }

    /** Helper for GET status checks with a plain URL (used by "Test connection"). */
    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
