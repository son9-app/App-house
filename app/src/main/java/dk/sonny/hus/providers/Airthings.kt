package dk.sonny.hus.providers

import dk.sonny.hus.ApiException
import dk.sonny.hus.Device
import dk.sonny.hus.Http
import dk.sonny.hus.Provider
import dk.sonny.hus.Source
import dk.sonny.hus.Store
import dk.sonny.hus.pretty
import org.json.JSONObject
import kotlin.math.roundToInt

/** Airthings Consumer API (official). Client ID/secret from the Airthings dashboard. */
class Airthings(private val store: Store) : Provider {
    override val source = Source.AIRTHINGS

    companion object {
        const val CLIENT_ID = "air_client_id"
        const val CLIENT_SECRET = "air_client_secret"
        private const val API = "https://consumer-api.airthings.com/v1"
    }

    private var token: String? = null
    private var tokenExpires = 0L

    override fun configured() = store.get(CLIENT_ID).isNotBlank() && store.get(CLIENT_SECRET).isNotBlank()

    private fun token(): String {
        token?.let { if (System.currentTimeMillis() < tokenExpires) return it }
        val (code, text) = Http.request(
            "https://accounts-api.airthings.com/v1/token", "POST",
            headers = mapOf("Accept" to Http.JSON),
            body = Http.form(
                "grant_type" to "client_credentials",
                "client_id" to store.get(CLIENT_ID),
                "client_secret" to store.get(CLIENT_SECRET),
            ),
            contentType = Http.FORM,
        )
        if (code !in 200..299) {
            val why = runCatching {
                val e = JSONObject(text)
                e.optString("error_description").ifBlank { e.optString("error") }
            }.getOrDefault("").ifBlank { text.take(120) }
            throw ApiException("Login failed (HTTP $code): $why")
        }
        val j = JSONObject(text)
        tokenExpires = System.currentTimeMillis() + (j.optLong("expires_in", 3600) - 60) * 1000L
        return j.getString("access_token").also { token = it }
    }

    private fun get(path: String): JSONObject {
        val (code, text) = Http.request(API + path, headers = mapOf("Authorization" to "Bearer ${token()}"))
        if (code !in 200..299) throw ApiException("HTTP $code")
        return JSONObject(text)
    }

    override fun devices(): List<Device> {
        val accounts = get("/accounts").optJSONArray("accounts") ?: return emptyList()
        if (accounts.length() == 0) return emptyList()
        val account = accounts.getJSONObject(0).getString("id")

        val names = mutableMapOf<String, Pair<String, String>>()
        get("/accounts/$account/devices").optJSONArray("devices")?.let { arr ->
            for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i)
                names[d.getString("serialNumber")] = d.optString("name") to d.optString("type")
            }
        }

        val results = get("/accounts/$account/sensors?unit=metric").optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).map { i ->
            val r = results.getJSONObject(i)
            val sn = r.getString("serialNumber")
            val (name, type) = names[sn] ?: ("Airthings $sn" to "")
            val lines = mutableListOf<String>()
            r.optJSONArray("sensors")?.let { s ->
                for (j in 0 until s.length()) {
                    val x = s.getJSONObject(j)
                    label(x.optString("sensorType"))?.let { l ->
                        lines += "$l ${number(x.optDouble("value"))} ${unit(x.optString("unit"))}".trim()
                    }
                }
            }
            if (r.has("batteryPercentage") && !r.isNull("batteryPercentage")) lines += "Battery ${r.optInt("batteryPercentage")} %"
            Device(sn, source, name.ifBlank { "Airthings $sn" }, pretty(type), true, lines)
        }
    }

    private fun label(type: String) = when (type) {
        "radonShortTermAvg" -> "Radon"
        "co2" -> "CO₂"
        "temp" -> "Temperature"
        "humidity" -> "Humidity"
        "voc" -> "VOC"
        "pm25" -> "PM2.5"
        "pm1" -> "PM1"
        "pressure" -> "Pressure"
        else -> null // skips light, sound etc.
    }

    private fun unit(u: String) = when (u) {
        "bq" -> "Bq/m³"; "c" -> "°C"; "pct" -> "%"; "ppm" -> "ppm"; "ppb" -> "ppb"
        "mgpc" -> "µg/m³"; "hpa", "mbar" -> "hPa"; else -> u
    }

    private fun number(v: Double) = if (v.isNaN()) "–" else if (v >= 100 || v == Math.floor(v)) v.roundToInt().toString() else "%.1f".format(v)
}
