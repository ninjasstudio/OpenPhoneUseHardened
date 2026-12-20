package com.phoneuse.hardened

import android.os.SystemClock
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.Proxy
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Android owns TLS and the header. The Rust engine never receives the credential. */
internal class Provider(plan: JSONObject) {
    private val route = plan.getString("route")
    val run = Core.start(plan)
    private var active: HttpsURLConnection? = null
    private var cancelled = false

    fun cancel() {
        val connection = synchronized(this) {
            cancelled = true
            Core.call("Cancel", "run" to run)
            active
        }
        connection?.disconnect()
    }

    fun send(key: String, screen: JSONObject? = null, offer: String? = null): JSONObject {
        require(key.matches(Regex("[!-~]{1,512}")))
        val request = if (offer != null) Core.call("Offer", "run" to run, "sdp" to offer)
            else Core.call("Prepare", "run" to run, "screen" to screen, "now" to SystemClock.elapsedRealtime())
        val body = request.getString("body").toByteArray()
        val http = URL(request.getString("url")).openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        try {
            http.instanceFollowRedirects = false
            http.useCaches = false
            http.connectTimeout = 10000
            http.readTimeout = if (route == "ASTRA") 90000 else 30000
            http.requestMethod = "POST"
            http.doOutput = true
            http.setRequestProperty("Content-Type", "application/json")
            http.setRequestProperty("Authorization", "Bearer $key")
            http.setFixedLengthStreamingMode(body.size)
            synchronized(this) {
                check(!cancelled)
                Core.call("Begin", "run" to run, "route" to route, "time" to System.currentTimeMillis())
                active = http
            }
            val status: Int
            val response: String
            try {
                http.outputStream.use { it.write(body) }
                status = http.responseCode
                response = if (status == 200 || status == 201) http.inputStream.use { stream ->
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        check(bytes.size() + n <= 262144)
                        bytes.write(buffer, 0, n)
                    }
                    bytes.toString("UTF-8")
                } else ""
            } catch (_: Exception) {
                return finish(0, "")
            }
            return finish(status, response)
        } finally {
            synchronized(this) { active = null }
            http.disconnect()
        }
    }

    private fun finish(status: Int, response: String) =
        Core.call("Finish", "run" to run, "code" to status, "body" to response)
}
