package dk.sonny.hus

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Where a device comes from. */
enum class Source(val label: String) {
    LG("LG ThinQ"),
    HOME_CONNECT("Home Connect"),
    AIRTHINGS("Airthings"),
    TUYA("SmartLife"),
    BSK("BSK ventilation"),
}

/** A switch the app can flip (only SmartLife/Tuya in this version). */
data class Toggle(val code: String, val on: Boolean)

enum class Level(val label: String) { GOOD("Good"), FAIR("Fair"), POOR("Poor") }

/** One measured value, shown as a tile. */
data class Reading(val label: String, val value: String, val unit: String, val level: Level? = null)

data class Device(
    val id: String,
    val source: Source,
    val name: String,
    val kind: String,
    val online: Boolean,
    val lines: List<String>,
    val toggle: Toggle? = null,
    val readings: List<Reading> = emptyList(),
)

/** Every brand implements this. */
interface Provider {
    val source: Source
    fun configured(): Boolean
    fun devices(): List<Device> // blocking, call off the main thread
    fun setSwitch(deviceId: String, code: String, on: Boolean) {
        throw ApiException("Switching isn't supported for this device")
    }
}

class ApiException(message: String) : Exception(message)

/** Keys and tokens, kept in the app's private storage on the phone. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("hus", Context.MODE_PRIVATE)
    fun get(key: String, default: String = ""): String = prefs.getString(key, default) ?: default
    fun set(key: String, value: String) = prefs.edit().putString(key, value.trim()).apply()
    fun getLong(key: String): Long = prefs.getLong(key, 0L)
    fun setLong(key: String, value: Long) = prefs.edit().putLong(key, value).apply()
}

object Http {
    const val FORM = "application/x-www-form-urlencoded"
    const val JSON = "application/json"

    /** Returns (status code, body). Never throws on HTTP errors, only on network errors. */
    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        contentType: String? = null,
    ): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                contentType?.let { c.setRequestProperty("Content-Type", it) }
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            c.disconnect()
        }
    }

    fun form(vararg params: Pair<String, String>): String =
        params.joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

/** "BSH.Common.EnumType.OperationState.Run" -> "Run", "currentTemperature" -> "Current temperature" */
fun pretty(raw: String): String {
    val s = raw.substringAfterLast('.')
        .replace('_', ' ')
        .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
        .trim()
        .lowercase()
    return s.replaceFirstChar { it.uppercase() }
}

fun minutesText(total: Int): String =
    if (total >= 60) "${total / 60} h ${total % 60} min" else "$total min"
