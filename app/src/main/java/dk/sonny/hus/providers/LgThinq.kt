package dk.sonny.hus.providers

import android.util.Base64
import dk.sonny.hus.ApiException
import dk.sonny.hus.Device
import dk.sonny.hus.Http
import dk.sonny.hus.Provider
import dk.sonny.hus.Source
import dk.sonny.hus.Store
import dk.sonny.hus.minutesText
import dk.sonny.hus.pretty
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.UUID

/**
 * LG ThinQ Connect (official API), using a Personal Access Token
 * from https://connect-pat.lgthinq.com . Read-only in this version.
 */
class LgThinq(private val store: Store) : Provider {
    override val source = Source.LG

    companion object {
        const val PAT = "lg_pat"
        private const val CLIENT_ID = "lg_client_id"
        // Public key from LG's own SDK (thinqconnect, Apache-2.0)
        private const val API_KEY = "v6GFvkweNo7DK7yD3ylIZ9w52aKBU0eJ7wLXkSR3"
        // Europe (Denmark is in LG's "EIC" region)
        private const val BASE = "https://api-eic.lgthinq.com/"
    }

    override fun configured() = store.get(PAT).isNotBlank()

    private fun headers(): Map<String, String> {
        var clientId = store.get(CLIENT_ID)
        if (clientId.isBlank()) {
            clientId = "hus-" + UUID.randomUUID()
            store.set(CLIENT_ID, clientId)
        }
        val u = UUID.randomUUID()
        val bytes = ByteBuffer.allocate(16).putLong(u.mostSignificantBits).putLong(u.leastSignificantBits).array()
        val messageId = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return mapOf(
            "Authorization" to "Bearer ${store.get(PAT)}",
            "x-country" to "DK",
            "x-message-id" to messageId,
            "x-client-id" to clientId,
            "x-api-key" to API_KEY,
            "x-service-phase" to "OP",
        )
    }

    private fun call(path: String): Any? {
        val (code, text) = Http.request(BASE + path, headers = headers())
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (code !in 200..299) {
            val msg = json?.optJSONObject("error")?.optString("message")
            throw ApiException(if (msg.isNullOrBlank()) "HTTP $code" else msg)
        }
        return json?.opt("response")
    }

    override fun devices(): List<Device> {
        val list = call("devices") as? JSONArray ?: return emptyList()
        return (0 until list.length()).map { i ->
            val d = list.getJSONObject(i)
            val id = d.getString("deviceId")
            val info = d.optJSONObject("deviceInfo") ?: JSONObject()
            val type = info.optString("deviceType").removePrefix("DEVICE_")
            val kind = pretty(type)
            val name = info.optString("alias").ifBlank { kind }
            try {
                val state = call("devices/$id/state") as? JSONObject ?: JSONObject()
                Device(id, source, name, kind, true, describe(state))
            } catch (e: Exception) {
                Device(id, source, name, kind, false, listOf(e.message ?: "No status"))
            }
        }
    }

    /** Turns LG's nested state into a few readable lines. */
    private fun describe(state: JSONObject): List<String> {
        val leaves = linkedMapOf<String, Any>()
        fun walk(o: Any?) {
            when (o) {
                is JSONObject -> o.keys().forEach { k ->
                    val v = o.get(k)
                    if (v is JSONObject || v is JSONArray) walk(v) else leaves.putIfAbsent(k, v)
                }
                is JSONArray -> for (j in 0 until o.length()) walk(o.get(j))
            }
        }
        walk(state)

        val lines = mutableListOf<String>()
        leaves["currentState"]?.let { lines += pretty(it.toString()) }
        val h = (leaves["remainHour"] as? Number)?.toInt() ?: 0
        val m = (leaves["remainMinute"] as? Number)?.toInt() ?: 0
        if (h * 60 + m > 0) lines += "${minutesText(h * 60 + m)} left"
        leaves.filterKeys { it.contains("Temperature", ignoreCase = true) && !it.startsWith("min") && !it.startsWith("max") }
            .entries.take(2).forEach { lines += "${pretty(it.key)}: ${it.value}°" }
        leaves.filterKeys { it.endsWith("OperationMode") }
            .entries.take(1).forEach { lines += pretty(it.value.toString()) }
        if (lines.isEmpty()) leaves.entries.take(3).forEach { lines += "${pretty(it.key)}: ${pretty(it.value.toString())}" }
        return lines.distinct()
    }
}
