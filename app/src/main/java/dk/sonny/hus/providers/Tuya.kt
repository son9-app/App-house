package dk.sonny.hus.providers

import dk.sonny.hus.ApiException
import dk.sonny.hus.Device
import dk.sonny.hus.Http
import dk.sonny.hus.Provider
import dk.sonny.hus.Source
import dk.sonny.hus.Store
import dk.sonny.hus.Toggle
import dk.sonny.hus.pretty
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * SmartLife / Tuya via the official Tuya IoT cloud API.
 * Needs a cloud project at platform.tuya.com with your SmartLife account linked to it.
 * Can switch plugs and lights on/off.
 */
class Tuya(private val store: Store) : Provider {
    override val source = Source.TUYA

    companion object {
        const val ACCESS_ID = "tuya_id"
        const val ACCESS_SECRET = "tuya_secret"
        const val HOST = "tuya_host"
        const val DEFAULT_HOST = "openapi.tuyaeu.com" // Central Europe data center
        private val SWITCH_CODES = listOf("switch", "switch_1", "switch_led")
    }

    private var token: String? = null
    private var tokenExpires = 0L

    override fun configured() = store.get(ACCESS_ID).isNotBlank() && store.get(ACCESS_SECRET).isNotBlank()

    private fun sha256(s: String) =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun hmac(s: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(store.get(ACCESS_SECRET).toByteArray(), "HmacSHA256"))
        return mac.doFinal(s.toByteArray()).joinToString("") { "%02X".format(it) }
    }

    /** Signed request. pathAndQuery must have query keys in alphabetical order. */
    private fun call(method: String, pathAndQuery: String, body: String? = null, accessToken: String? = null): JSONObject {
        val id = store.get(ACCESS_ID)
        val t = System.currentTimeMillis().toString()
        val stringToSign = "$method\n${sha256(body ?: "")}\n\n$pathAndQuery"
        val headers = mutableMapOf(
            "client_id" to id,
            "sign" to hmac(id + (accessToken ?: "") + t + stringToSign),
            "t" to t,
            "sign_method" to "HMAC-SHA256",
        )
        accessToken?.let { headers["access_token"] = it }
        val host = store.get(HOST, DEFAULT_HOST).ifBlank { DEFAULT_HOST }
        val (code, text) = Http.request("https://$host$pathAndQuery", method, headers, body, if (body != null) Http.JSON else null)
        val j = runCatching { JSONObject(text) }.getOrElse { throw ApiException("HTTP $code") }
        if (!j.optBoolean("success")) throw ApiException(j.optString("msg", "HTTP $code"))
        return j
    }

    private fun token(): String {
        token?.let { if (System.currentTimeMillis() < tokenExpires) return it }
        val r = call("GET", "/v1.0/token?grant_type=1").getJSONObject("result")
        tokenExpires = System.currentTimeMillis() + (r.optLong("expire_time", 7200) - 60) * 1000L
        return r.getString("access_token").also { token = it }
    }

    override fun devices(): List<Device> {
        val all = mutableListOf<JSONObject>()
        var lastRowKey: String? = null
        repeat(5) { // up to 250 devices
            val query = if (lastRowKey != null) "last_row_key=$lastRowKey&size=50" else "size=50"
            val result = call("GET", "/v1.0/iot-01/associated-users/devices?$query", accessToken = token()).getJSONObject("result")
            result.optJSONArray("devices")?.let { arr -> for (i in 0 until arr.length()) all += arr.getJSONObject(i) }
            if (!result.optBoolean("has_more")) return all.map(::toDevice)
            lastRowKey = result.optString("last_row_key").ifBlank { return all.map(::toDevice) }
        }
        return all.map(::toDevice)
    }

    private fun toDevice(d: JSONObject): Device {
        val status = d.optJSONArray("status") ?: JSONArray()
        var toggle: Toggle? = null
        val lines = mutableListOf<String>()
        for (i in 0 until status.length()) {
            val s = status.getJSONObject(i)
            val code = s.optString("code")
            val value = s.opt("value")
            if (toggle == null && code in SWITCH_CODES && value is Boolean) toggle = Toggle(code, value)
            else if (code == "cur_power" && value is Number) lines += "Power ${value.toDouble() / 10} W"
        }
        toggle?.let { lines.add(0, if (it.on) "On" else "Off") }
        return Device(
            id = d.getString("id"),
            source = source,
            name = d.optString("name"),
            kind = pretty(d.optString("product_name").ifBlank { d.optString("category") }),
            online = d.optBoolean("online"),
            lines = lines,
            toggle = toggle,
        )
    }

    override fun setSwitch(deviceId: String, code: String, on: Boolean) {
        val body = JSONObject().put("commands", JSONArray().put(JSONObject().put("code", code).put("value", on))).toString()
        call("POST", "/v1.0/iot-03/devices/$deviceId/commands", body, token())
    }
}
