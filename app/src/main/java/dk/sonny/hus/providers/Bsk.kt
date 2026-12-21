package dk.sonny.hus.providers

import dk.sonny.hus.ApiException
import dk.sonny.hus.Device
import dk.sonny.hus.Http
import dk.sonny.hus.Level
import dk.sonny.hus.Provider
import dk.sonny.hus.Reading
import dk.sonny.hus.Source
import dk.sonny.hus.Store
import dk.sonny.hus.Toggle
import dk.sonny.hus.pretty
import kotlin.math.roundToInt

/**
 * BSK Zephyr ventilation, read directly over your home Wi-Fi (no cloud, no login).
 * The unit must be set to "Home Assistant Setup" in the BSK Connect Android app.
 * Works only when the phone is on the same Wi-Fi as the units.
 * Based on the community project github.com/davideciarmiello/ha-bskzephyr-lan
 */
class Bsk(private val store: Store) : Provider {
    override val source = Source.BSK

    companion object {
        const val HOSTS = "bsk_hosts" // IP addresses, separated by commas
        private val ROW = Regex("<p><b>([^<:]+):</b>(.*?)</p>")
    }

    private fun hosts() = store.get(HOSTS).split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }

    override fun configured() = hosts().isNotEmpty()

    override fun devices(): List<Device> = hosts().map { ip ->
        try {
            read(ip)
        } catch (e: Exception) {
            Device(ip, source, "Ventilation $ip", "Not reachable · are you on home Wi-Fi?", false, emptyList())
        }
    }

    private fun read(ip: String): Device {
        val (code, html) = Http.request("http://$ip/")
        if (code !in 200..299) throw ApiException("HTTP $code")
        val v = mutableMapOf<String, String>()
        ROW.findAll(html).forEach { m -> v[m.groupValues[1].trim().lowercase().replace(' ', '_')] = m.groupValues[2].trim() }
        if (v["fan_speed"] == null && v["operation_mode"] == null) throw ApiException("Not a BSK unit in LAN mode")

        fun num(key: String) = v[key]?.replace(Regex("[^0-9.,-]"), "")?.replace(',', '.')?.toDoubleOrNull()
        val on = v["power"]?.let { it == "1" || it.equals("on", true) || it.equals("true", true) } ?: true

        val readings = mutableListOf<Reading>()
        num("humidity")?.let { h ->
            val level = when { h < 25 || h >= 70 -> Level.POOR; h < 30 || h >= 60 -> Level.FAIR; else -> Level.GOOD }
            readings += Reading("Humidity", h.roundToInt().toString(), "%", level)
        }
        num("temperature")?.let { readings += Reading("Temperature", "%.1f".format(it), "°C") }
        num("fan_speed")?.let { s -> readings += Reading("Fan", speedName(s.toInt()), "${s.toInt()} %") }

        val lines = mutableListOf<String>()
        v["operation_mode"]?.let { lines += modeName(it) }
        if (v["humidity_boost"].let { it == "1" || it.equals("on", true) }) lines += "Humidity boost running"
        num("filter_timer")?.let { lines += "Filter ${it.toInt()} h" }

        val model = v["model"].orEmpty()
        val name = when {
            "Mini" in model -> "Zephyr Mini"
            model.isNotBlank() -> "Zephyr"
            else -> "Ventilation"
        } + " · " + ip.substringAfterLast('.')
        return Device(ip, source, name, if (on) "On" else "Off", true, lines, Toggle("power", on), readings)
    }

    private fun speedName(s: Int) = when {
        s >= 80 -> "High"; s >= 55 -> "Medium"; s >= 30 -> "Low"; else -> "Night"
    }

    private fun modeName(m: String) = when (m.trim().lowercase()) {
        "cycle" -> "Heat recovery (cycle)"
        "intake", "supply" -> "Supply air in"
        "exhaust", "extract" -> "Extract air out"
        else -> pretty(m)
    }

    override fun setSwitch(deviceId: String, code: String, on: Boolean) {
        val (status, _) = Http.request("http://$deviceId/" + (if (on) "on" else "off"), "POST", body = "", contentType = Http.FORM)
        if (status !in 200..299) throw ApiException("HTTP $status")
    }
}
