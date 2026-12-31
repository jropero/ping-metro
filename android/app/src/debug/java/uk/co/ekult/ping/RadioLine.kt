package uk.co.ekult.ping

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the trial's pages need of the lines [RadioProbe] writes. */
@Serializable
data class RadioLine(
    val t: Long,
    val link: String? = null,
    val address: String? = null,
    val name: String? = null,
    /** Since the last position, only when the GPS was used. */
    val metres: Int? = null,
    val battery: Power? = null,
    val wifi: Wifi? = null,
    val ble: Ble? = null,
) {
    @Serializable
    data class Power(val at: Long, val uAh: Long, val plugged: Boolean, val screen: Boolean)

    @Serializable
    data class Wifi(val error: String? = null, val joined: Ap? = null, val aps: List<Ap> = emptyList())

    @Serializable
    data class Ap(val ssid: String? = null, val bssid: String? = null, val level: Int = 0)

    @Serializable
    data class Ble(val error: String? = null, val failed: Int? = null, val adverts: List<Advert> = emptyList())

    @Serializable
    data class Advert(
        val address: String,
        val kind: String = "",
        val name: String? = null,
        val bond: Int = 0,
        val rssi: Int = 0,
        val raw: String = "",
    ) {
        /** Can be recognised another day. */
        val lasting get() = kind == "public" || kind == "static" || bond == BONDED
    }

    companion object {
        private const val BONDED = 12
        private val json = Json { ignoreUnknownKeys = true }

        /** Null for a line that is still being written. */
        fun of(text: String) = runCatching { json.decodeFromString<RadioLine>(text) }.getOrNull()
    }
}

/**
 * The same scans with every name and address changed for a number, always the same one for the same thing.
 * Of the raw advert only the maker is left. Times and signals stay: they are what there is to look at.
 */
class Disguise {
    private val numbers = HashMap<String, Int>()

    private fun number(text: String) = numbers.getOrPut(text) { numbers.size + 1 }
    private fun network(ssid: String?) = ssid?.trim('"')?.let { if (it.isEmpty()) it else "Red ${number("n$it")}" }
    private fun address(real: String) = "id-${number("a$real")}"
    private fun device(address: String, name: String?) = name?.ifEmpty { null }?.let { "Aparato ${number("a$address")}" }

    fun of(line: RadioLine) = line.copy(
        address = line.address?.let(::address),
        name = line.address?.let { device(it, line.name) },
        wifi = line.wifi?.let { wifi ->
            wifi.copy(joined = wifi.joined?.let(::point), aps = wifi.aps.map(::point))
        },
        ble = line.ble?.let { ble ->
            ble.copy(
                adverts = ble.adverts.map {
                    it.copy(address = address(it.address), name = device(it.address, it.name), raw = onlyMaker(it.raw))
                },
            )
        },
    )

    private fun point(ap: RadioLine.Ap) = ap.copy(ssid = network(ap.ssid), bssid = ap.bssid?.let(::address))
}

private val MAKERS = mapOf(0x004C to "Apple", 0x0006 to "Microsoft", 0x0075 to "Samsung", 0x00E0 to "Google")

/** The company in an advert (hex): blocks of length, type and data; type FF starts with the company, low byte first. */
private fun makerId(raw: String): Int? {
    val bytes = raw.chunked(2).mapNotNull { it.toIntOrNull(16) }
    var at = 0
    while (at + 1 < bytes.size && bytes[at] > 0) {
        if (bytes[at + 1] == 0xFF && at + 3 < bytes.size) return bytes[at + 2] or (bytes[at + 3] shl 8)
        at += bytes[at] + 1
    }
    return null
}

/** Only the few that say something to a person. */
fun makerOf(raw: String) = makerId(raw)?.let(MAKERS::get)

private fun onlyMaker(raw: String) = makerId(raw)?.let { "03ff%02x%02x".format(it and 0xFF, it shr 8) }.orEmpty()
