package dk.sonny.hus.providers

import dk.sonny.hus.ApiException
import dk.sonny.hus.Device
import dk.sonny.hus.Http
import dk.sonny.hus.Provider
import dk.sonny.hus.Source
import dk.sonny.hus.Store
import dk.sonny.hus.minutesText
import dk.sonny.hus.pretty
import org.json.JSONObject

/**
 * Home Connect (Bosch, Siemens, Neff, Gaggenau), official API.
 * Login uses OAuth "device flow": the app shows a code, you approve it in the browser.
 * Read-only in this version.
 */
class HomeConnect(private val store: Store) : Provider {
    override val source = Source.HOME_CONNECT

    companion object {
        const val CLIENT_ID = "hc_client_id"
        const val CLIENT_SECRET = "hc_client_secret"
        private const val ACCESS = "hc_access"
        private const val REFRESH = "hc_refresh"
        private const val EXPIRES = "hc_expires"
        private const val BASE = "https://api.home-connect.com"
        private const val SCOPE = "IdentifyAppliance Monitor"
        private const val ACCEPT = "application/vnd.bsh.sdk.v1+json"
    }

    data class Login(val userCode: String, val url: String, val deviceCode: String, val intervalSec: Int, val expiresAt: Long)

    override fun configured() = store.get(REFRESH).isNotBlank()

    fun startLogin(): Login {
        val (code, text) = Http.request(
            "$BASE/security/oauth/device_authorization", "POST",
            body = Http.form("client_id" to store.get(CLIENT_ID), "scope" to SCOPE), contentType = Http.FORM,
        )
        if (code !in 200..299) throw ApiException("Home Connect login failed (HTTP $code). Check the client ID.")
        val j = JSONObject(text)
        return Login(
            userCode = j.getString("user_code"),
            url = j.optString("verification_uri_complete").ifBlank { j.getString("verification_uri") },
            deviceCode = j.getString("device_code"),
            intervalSec = j.optInt("interval", 5),
            expiresAt = System.currentTimeMillis() + j.optInt("expires_in", 300) * 1000L,
        )
    }

    /** true = logged in, false = still waiting for you to approve. */
    fun pollLogin(login: Login): Boolean {
        val (code, text) = Http.request(
            "$BASE/security/oauth/token", "POST",
            body = Http.form("grant_type" to "device_code", "device_code" to login.deviceCode, "client_id" to store.get(CLIENT_ID)),
            contentType = Http.FORM,
        )
        if (code in 200..299) {
            saveTokens(JSONObject(text)); return true
        }
        val err = runCatching { JSONObject(text).optString("error") }.getOrDefault("")
        if (err == "authorization_pending" || err == "slow_down") return false
        throw ApiException("Home Connect login: ${err.ifBlank { "HTTP $code" }}")
    }

    private fun saveTokens(j: JSONObject) {
        store.set(ACCESS, j.getString("access_token"))
        j.optString("refresh_token").takeIf { it.isNotBlank() }?.let { store.set(REFRESH, it) }
        store.setLong(EXPIRES, System.currentTimeMillis() + j.optLong("expires_in", 86400) * 1000L)
    }

    private fun token(): String {
        if (store.getLong(EXPIRES) - System.currentTimeMillis() < 5 * 60_000) {
            val (code, text) = Http.request(
                "$BASE/security/oauth/token", "POST",
                body = Http.form(
                    "grant_type" to "refresh_token",
                    "refresh_token" to store.get(REFRESH),
                    "client_secret" to store.get(CLIENT_SECRET),
                ),
                contentType = Http.FORM,
            )
            if (code !in 200..299) throw ApiException("Session expired, log in to Home Connect again in Settings")
            saveTokens(JSONObject(text))
        }
        return store.get(ACCESS)
    }

    private fun get(path: String): Pair<Int, JSONObject?> {
        val (code, text) = Http.request(
            BASE + path,
            headers = mapOf("Authorization" to "Bearer ${token()}", "Accept" to ACCEPT),
        )
        return code to runCatching { JSONObject(text) }.getOrNull()
    }

    override fun devices(): List<Device> {
        val (code, json) = get("/api/homeappliances")
        if (code !in 200..299) throw ApiException("HTTP $code")
        val arr = json?.optJSONObject("data")?.optJSONArray("homeappliances") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val a = arr.getJSONObject(i)
            val id = a.getString("haId")
            val kind = pretty(a.optString("type"))
            val name = a.optString("name").ifBlank { kind }
            val online = a.optBoolean("connected")
            Device(id, source, name, kind, online, if (online) describe(id) else emptyList())
        }
    }

    private fun describe(id: String): List<String> {
        val lines = mutableListOf<String>()
        val (sc, status) = get("/api/homeappliances/$id/status")
        if (sc in 200..299) {
            val list = status?.optJSONObject("data")?.optJSONArray("status")
            val values = mutableMapOf<String, String>()
            if (list != null) for (j in 0 until list.length()) {
                val s = list.getJSONObject(j)
                values[s.optString("key")] = s.opt("value")?.toString() ?: ""
            }
            values["BSH.Common.Status.OperationState"]?.let { lines += pretty(it) }
            values["BSH.Common.Status.DoorState"]?.let { lines += "Door ${pretty(it).lowercase()}" }
        }
        // Running program: name, time left, progress (404/409 when nothing runs)
        val (pc, prog) = get("/api/homeappliances/$id/programs/active")
        if (pc in 200..299) {
            val data = prog?.optJSONObject("data")
            data?.optString("key")?.takeIf { it.isNotBlank() }?.let { lines += pretty(it) }
            val opts = data?.optJSONArray("options")
            if (opts != null) for (j in 0 until opts.length()) {
                val o = opts.getJSONObject(j)
                when (o.optString("key")) {
                    "BSH.Common.Option.RemainingProgramTime" -> lines += "${minutesText(o.optInt("value") / 60)} left"
                    "BSH.Common.Option.ProgramProgress" -> lines += "${o.optInt("value")} % done"
                }
            }
        }
        return lines
    }
}
