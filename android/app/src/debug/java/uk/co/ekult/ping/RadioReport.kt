package uk.co.ekult.ping

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** How much of the usual access points must be there to call it the same place. */
private const val SAME_PLACE = 0.35
private const val CLEARLY_SAME = 0.7
/** Scans in a row (15 min) that make a place: fewer is passing by. */
private const val STAY_SCANS = 3
private const val SCAN_SECS = 300L
/** Longer than the hour without scans at night. */
private const val MAX_GAP_SECS = 75 * 60L
private const val SAME_SPOT_METRES = 100
private const val ELSEWHERE_METRES = 250

/** A network (by name, or by access point if it has none) or a Bluetooth device, over all the scans. */
class Thing(val id: String, val wifi: Boolean, val lasting: Boolean, val first: Long) {
    var name: String? = null
    var maker: String? = null
    var last = first
    var scans = 0
    val places = HashMap<Place, Int>()
    var moving = 0
    /** Seen in several places: it goes where the phone goes. */
    var companion = false

    val title get() = name ?: listOfNotNull("sin nombre", maker).joinToString(" · ")
}

/** Somewhere the phone stayed, recognised by the access points around. [color]: 0 for the most usual. */
class Place {
    internal val seen = HashMap<String, Int>()
    var scans = 0
        internal set
    var name = ""
        internal set
    var color = 0
        internal set

    /** Between 0 and 1: how much of what is usual here is in [points]. */
    internal fun likeness(points: Set<String>): Double {
        val usual = seen.values.sum().toDouble() / scans
        return points.sumOf { (seen[it] ?: 0).toDouble() / scans } / minOf(points.size.toDouble(), usual)
    }

    internal fun likeness(other: Place): Double {
        val shared = seen.keys.sumOf { minOf(seen.getValue(it).toDouble() / scans, (other.seen[it] ?: 0).toDouble() / other.scans) }
        return shared / minOf(seen.values.sum().toDouble() / scans, other.seen.values.sum().toDouble() / other.scans)
    }

    internal fun add(points: Set<String>) {
        scans++
        points.forEach { seen.merge(it, 1, Int::plus) }
    }
}

/** One scan: what there was and how strong (dBm). [place] is null on the way or without networks. */
class Scan(val at: Long, val signals: Map<Thing, Int>, val joined: String?, val metres: Int?, internal val points: Set<String>) {
    var place: Place? = null
        internal set
}

/** Without a break in the same place, or on the way ([place] null). */
data class Stay(val place: Place?, val from: Long, val to: Long)

data class Link(val at: Long, val on: Boolean, val name: String)

data class Drain(val mAh: Double = 0.0, val hours: Double = 0.0) {
    val perHour get() = if (hours > 0) mAh / hours else null
}

/** GPS searches with a known position before: [same] place by Wi-Fi, and of those how many had really moved. */
data class GpsCheck(val searches: Int, val same: Int, val wrong: Int)

class RadioReport(
    val zone: ZoneId,
    val scans: List<Scan>,
    val things: Collection<Thing>,
    /** The most usual first. */
    val places: List<Place>,
    val stays: List<Stay>,
    val links: List<Link>,
    val withScans: Drain,
    val without: Drain,
    val problem: String?,
) {
    val days: List<LocalDate> = scans.map { dateOf(it.at) }.distinct()
    val companions = things.filter { it.companion }.sortedByDescending { it.scans }

    fun dateOf(at: Long): LocalDate = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()

    fun hoursIn(place: Place) = stays.filter { it.place == place }.sumOf { it.to - it.from } / 3600.0

    /** Bluetooth devices with a changing address, per scan: mostly the phones and watches of people around. */
    fun crowdIn(place: Place) = scans.filter { it.place == place }
        .let { here -> here.sumOf { scan -> scan.signals.keys.count { !it.wifi && !it.lasting } }.toDouble() / here.size }

    /** What is usually in a place and does not go along, most constant first, with its share of the scans. */
    fun usualIn(place: Place, wifi: Boolean): List<Pair<Thing, Double>> =
        things.filter { it.wifi == wifi && it.lasting && !it.companion }
            .map { it to (it.places[place] ?: 0).toDouble() / place.scans }
            .filter { it.second >= 0.2 }.sortedByDescending { it.second }

    val gps: GpsCheck by lazy {
        var searches = 0
        var same = 0
        var wrong = 0
        var last = 0
        scans.forEachIndexed { i, scan ->
            val metres = scan.metres ?: return@forEachIndexed
            searches++
            // The first one has nothing before it to compare with.
            if (scan.place != null && searches > 1 && (last..i).all { scans[it].place == scan.place }) {
                if (metres <= SAME_SPOT_METRES) same++
                if (metres >= ELSEWHERE_METRES) { same++; wrong++ }
            }
            last = i
        }
        GpsCheck(searches, same, wrong)
    }

    /** Usual minute of the day of getting to and leaving a place, from at least two visits that did not last overnight. */
    fun usualTimes(place: Place): Pair<Int, Int>? {
        val visits = stays.filter { it.place == place && dateOf(it.from) == dateOf(it.to) }
        if (visits.size < 2 || visits.size * 2 < stays.count { it.place == place }) return null
        fun minute(at: Long) = Instant.ofEpochSecond(at).atZone(zone).toLocalTime().toSecondOfDay() / 60
        // By day the first arrival and the last leaving: a break in between is not another visit.
        val days = visits.groupBy { dateOf(it.from) }.values
        if (days.size < 2) return null
        return days.map { day -> minute(day.minOf { it.from }) }.sorted().let { it[it.size / 2] } to
            days.map { day -> minute(day.maxOf { it.to }) }.sorted().let { it[it.size / 2] }
    }
}

/** Reads line by line: a week may be tens of megabytes. */
fun radioReport(lines: Sequence<RadioLine>, zone: ZoneId = ZoneId.systemDefault()): RadioReport {
    val things = HashMap<String, Thing>()
    val scans = ArrayList<Scan>()
    val links = ArrayList<Link>()
    val drains = hashMapOf(true to Drain(), false to Drain())
    var before: RadioLine? = null
    var problem: String? = null
    for (line in lines) {
        if (line.link != null) links += Link(line.t, line.link == "on", line.name ?: line.address ?: "?")
        val power = line.battery ?: continue
        before?.let { last ->
            val from = last.battery ?: return@let
            val hours = (power.at - from.at) / 3_600_000.0
            val still = listOf(from, power).none { it.plugged || it.screen }
            if (still && hours in 0.0..0.2 && Instant.ofEpochSecond(last.t).atZone(zone).hour < NIGHT_ENDS) {
                val sum = drains.getValue(last.wifi != null)
                drains[last.wifi != null] = Drain(sum.mAh + (from.uAh - power.uAh) / 1000.0, sum.hours + hours)
            }
        }
        before = line
        if (line.wifi == null && line.ble == null) continue
        problem = listOfNotNull(
            line.wifi?.error?.let { "Wi-Fi: $it" },
            (line.ble?.error ?: line.ble?.failed?.toString())?.let { "Bluetooth: $it" },
        ).joinToString(". ").ifEmpty { null }
        scans += scanOf(line, things)
    }
    val places = findPlaces(scans)
    for (scan in scans) for (thing in scan.signals.keys) {
        scan.place?.let { thing.places.merge(it, 1, Int::plus) } ?: thing.moving++
    }
    for (thing in things.values) {
        val spots = thing.places.values.count { it >= 2 } + if (thing.moving >= 2) 1 else 0
        thing.companion = !thing.wifi && thing.lasting && spots >= 2 && thing.scans >= maxOf(6, scans.size * 3 / 100)
    }
    return RadioReport(
        zone, scans, things.values, places, staysOf(scans), links.asReversed(),
        drains.getValue(true), drains.getValue(false), problem,
    )
}

private fun scanOf(line: RadioLine, things: HashMap<String, Thing>): Scan {
    val signals = LinkedHashMap<Thing, Int>()
    fun saw(id: String, wifi: Boolean, lasting: Boolean, level: Int, name: String?, maker: String?) {
        val thing = things.getOrPut("$wifi$id") { Thing(id, wifi, lasting, line.t) }
        if (thing.name == null) thing.name = name?.ifEmpty { null }
        if (thing.maker == null) thing.maker = maker
        thing.last = line.t
        signals.merge(thing, level, ::maxOf)
    }
    val aps = line.wifi?.aps.orEmpty()
    for (ap in aps) saw(ap.ssid?.ifEmpty { null } ?: ap.bssid ?: continue, true, true, ap.level, ap.ssid, null)
    for (ad in line.ble?.adverts.orEmpty()) saw(ad.address, false, ad.lasting, ad.rssi, ad.name, makerOf(ad.raw))
    signals.keys.forEach { it.scans++ }
    return Scan(line.t, signals, line.wifi?.joined?.ssid?.trim('"'), line.metres, aps.mapNotNullTo(HashSet()) { it.bssid })
}

private fun findPlaces(scans: List<Scan>): List<Place> {
    val found = ArrayList<Place>()
    val of = arrayOfNulls<Place>(scans.size)
    scans.forEachIndexed { i, scan ->
        if (scan.points.isEmpty()) return@forEachIndexed
        // Most of the time nothing has changed since the scan before: no need to compare with all of them.
        val before = of.getOrNull(i - 1)?.takeIf { it.likeness(scan.points) >= CLEARLY_SAME }
        val best = before ?: found.map { it to it.likeness(scan.points) }.maxByOrNull { it.second }
            ?.takeIf { it.second >= SAME_PLACE }?.first
        of[i] = (best ?: Place().also(found::add)).also { it.add(scan.points) }
    }
    // One odd scan in the middle of a stay is not a trip.
    for (i in 1 until scans.size - 1) if (of[i] != of[i - 1] && of[i - 1] != null && of[i - 1] == of[i + 1]) of[i] = of[i - 1]
    val longest = HashMap<Place, Int>()
    var run = 0
    for (i in of.indices) {
        run = if (i > 0 && of[i] == of[i - 1] && scans[i].at - scans[i - 1].at <= MAX_GAP_SECS) run + 1 else 1
        of[i]?.let { longest.merge(it, run, ::maxOf) }
    }
    // A large place may have been taken for two, at both ends of it.
    val real = found.filter { (longest[it] ?: 0) >= STAY_SCANS }.sortedByDescending { it.scans }
    val same = HashMap<Place, Place>()
    for (place in real) same[place] = same.values.toSet().firstOrNull { it.likeness(place) >= SAME_PLACE } ?: place
    scans.forEachIndexed { i, scan -> scan.place = of[i]?.let(same::get) }
    val places = same.values.distinct()
    val taken = HashMap<String, Int>()
    for (place in places) {
        val here = scans.filter { it.place == place }
        place.scans = here.size
        val name = here.mapNotNull { it.joined?.ifEmpty { null } }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            ?: here.flatMap { scan -> scan.signals.entries.filter { it.key.wifi && it.key.name != null } }
                .groupBy({ it.key.name }, { 100 + it.value }).maxByOrNull { it.value.sum() }?.key
            ?: "sin nombre"
        val times = taken.merge(name, 1, Int::plus)!!
        place.name = if (times == 1) name else "$name ($times)"
    }
    return places.sortedByDescending { it.scans }.onEachIndexed { i, place -> place.color = i }
}

private fun staysOf(scans: List<Scan>): List<Stay> {
    val stays = ArrayList<Stay>()
    scans.forEachIndexed { i, scan ->
        val next = scans.getOrNull(i + 1)?.at
        val close = next != null && next - scan.at <= MAX_GAP_SECS
        // After a gap of an hour with another place behind it, nobody knows when it changed.
        val to = if (close && (next - scan.at <= 2 * SCAN_SECS || scans[i + 1].place == scan.place)) next else scan.at + SCAN_SECS
        val last = stays.lastOrNull()
        if (last != null && last.place == scan.place && last.to >= scan.at) {
            stays[stays.lastIndex] = last.copy(to = to)
        } else {
            stays += Stay(scan.place, scan.at, to)
        }
    }
    return stays
}

/** The scan nearest to a moment. */
fun List<Scan>.nearest(at: Long) = minByOrNull { abs(it.at - at) }

/** Something the week tells, in a few words. */
data class Finding(val label: String, val value: String, val detail: String)

fun findings(report: RadioReport): List<Finding> = buildList {
    val scans = report.scans
    val places = report.places
    if (scans.isEmpty()) return@buildList
    val known = scans.count { it.place != null }
    places.firstOrNull()?.let { main ->
        val hours = report.stays.sumOf { it.to - it.from } / 3600.0
        add(
            Finding(
                "dónde más tiempo", main.name,
                "${percent(report.hoursIn(main) / hours)} del tiempo. Lugares reconocidos por su Wi-Fi en ${percent(known.toDouble() / scans.size)} de las búsquedas; el resto, de camino.",
            ),
        )
    }
    if (report.companions.isNotEmpty()) {
        add(
            Finding(
                "siempre contigo", report.companions.take(3).joinToString { it.title },
                "Aparatos vistos en varios sitios: van donde va el móvil." +
                    (report.companions.size - 3).let { if (it > 0) " Y $it más." else "" },
            ),
        )
    }
    report.gps.let { gps ->
        if (gps.searches >= 5) {
            add(
                Finding(
                    "GPS que sobraba", percent(gps.same.toDouble() / gps.searches),
                    "En ${gps.same} de ${gps.searches} búsquedas de GPS, el Wi-Fi ya decía que seguías en el mismo lugar. " +
                        if (gps.wrong == 0) "Nunca se equivocó." else "Se equivocó ${gps.wrong} veces: te habías movido más de $ELSEWHERE_METRES m.",
                ),
            )
        }
    }
    val with = report.withScans.perHour
    val without = report.without.perHour
    add(
        if (with != null && without != null) {
            Finding(
                "lo que gastan las búsquedas", "%+.1f mAh/h".format(with - without),
                "De noche: %.1f con búsquedas (%.0f h) y %.1f sin ellas (%.0f h).".format(with, report.withScans.hours, without, report.without.hours),
            )
        } else {
            Finding("lo que gastan las búsquedas", "aún no se sabe", "Hace falta una noche sin cargador, de 0:00 a 7:00.")
        },
    )
    if (places.size > 1) {
        val busy = places.maxBy(report::crowdIn)
        add(
            Finding(
                "con más gente", busy.name,
                "Unos ${report.crowdIn(busy).toInt()} aparatos de paso en cada búsqueda. En ${places[0].name}, ${report.crowdIn(places[0]).toInt()}.",
            ),
        )
    }
}

private fun percent(part: Double) = "${(part * 100).toInt()} %"
