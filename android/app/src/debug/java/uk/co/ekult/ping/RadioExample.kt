package uk.co.ekult.ping

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random

/** An invented week ending [now], as text like [RadioProbe]'s and about as long. Nothing real in it. */
class RadioExample(private val now: Long, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val random = Random(7)
    private fun chance(part: Double) = random.nextDouble() < part
    private fun hex(bytes: Int) = random.nextBytes(bytes).toHexString()
    private fun address() = List(6) { hex(1) }.joinToString(":")

    private inner class Net(val name: String, val level: Int, val share: Double) {
        val bssid = address()
        val rest = """"frequency":2437,"width":1,"capabilities":"[WPA2-PSK-CCMP][ESS]","elements":["${hex(450)}"]"""
        fun json() = """{"ssid":"$name","bssid":"$bssid","level":${level + random.nextInt(-5, 6)},$rest}"""
    }

    private inner class Gadget(val name: String?, val kind: String, val share: Double, val level: Int = -75, maker: Int? = null) {
        val address = address()
        val raw = "02011a" + maker?.let { "0aff%02x%02x".format(it and 255, it shr 8) + hex(7) }.orEmpty()
        fun json() = """{"address":"$address","kind":"$kind",${name?.let { """"name":"$it",""" }.orEmpty()}""" +
            """"bond":10,"rssi":${level + random.nextInt(-6, 7)},"raw":"$raw"}"""
    }

    private inner class Spot(val main: String, others: List<String>, neighbours: Int, val crowd: Int, val joins: Boolean, vararg val gadgets: Gadget) {
        val nets = listOf(Net(main, -48, 1.0), Net(main, -63, 0.95)) +
            others.map { Net(it, random.nextInt(-86, -66), random.nextDouble(0.3, 0.95)) } +
            List(neighbours) { Net(if (chance(0.3)) "" else "Vecino-${random.nextInt(100, 999)}", random.nextInt(-91, -80), random.nextDouble(0.05, 0.4)) }
    }

    private val home = Spot(
        "Casa Ejemplo", listOf("Fibra Luna", "Router Sol", "Piso 2B", "TV Salón"), 14, 9, true,
        Gadget("Tele del salón", "public", 0.97, -60), Gadget("Altavoz cocina", "public", 0.9, -68), Gadget("Impresora", "public", 0.85),
        Gadget("Báscula", "static", 0.3), Gadget(null, "static", 0.8, -82, 0x75), Gadget(null, "public", 0.7, -80, 0x06),
    )
    private val work = Spot(
        "Oficina Ejemplo", listOf("Oficina Invitados", "Sala Norte", "Cafetería"), 30, 25, true,
        Gadget("Pantalla sala 1", "public", 0.9), Gadget("Teclado mesa 4", "static", 0.6), Gadget("Proyector", "public", 0.5),
        *Array(10) { Gadget(null, "static", 0.4, -84, 0x4C) },
    )
    private val gym = Spot("Gimnasio Demo", listOf("Socios"), 10, 14, false, Gadget("Cinta 3", "public", 0.8), Gadget("Bici 7", "public", 0.8))
    private val family = Spot("Familia Demo", listOf("Río", "Portal 7"), 8, 5, false, Gadget("Tele grande", "public", 0.95))
    private val shops = Spot("Centro Comercial", listOf("Zapatos", "Cine Gratis", "Súper"), 50, 40, false, *Array(15) { Gadget(null, "static", 0.5, -85) })
    private val mine = listOf(Gadget("Mi reloj", "public", 0.93, -50), Gadget("Mis auriculares", "public", 0.4, -55))
    private val car = Gadget("Mi coche", "public", 1.0, -50)

    /** Null on the way. */
    private fun at(day: DayOfWeek, hour: Double): Spot? = when (day) {
        DayOfWeek.SATURDAY -> when (hour) { in 11.4..14.0 -> shops; in 11.0..14.4 -> null; else -> home }
        DayOfWeek.SUNDAY -> when (hour) { in 12.8..18.0 -> family; in 12.0..18.8 -> null; else -> home }
        else -> when {
            hour in 8.6..17.5 -> if (hour in 13.0..13.3) null else work
            hour in 8.0..18.1 -> null
            day == DayOfWeek.MONDAY || day == DayOfWeek.WEDNESDAY ->
                when (hour) { in 18.1..19.6 -> gym; in 19.6..19.9 -> null; else -> home }
            else -> home
        }
    }

    fun lines(): Sequence<String> = sequence {
        var uAh = 4_000_000
        var driving = false
        for (t in now - KEEP_SECS until now step 300) {
            val time = Instant.ofEpochSecond(t).atZone(zone)
            val spot = at(time.dayOfWeek, time.hour + time.minute / 60.0)
            val scan = scansAt(time.hour)
            val night = time.hour < NIGHT_ENDS
            val screen = !night && chance(0.25)
            val plugged = time.hour in 20..22
            uAh = when {
                plugged -> minOf(5_000_000, uAh + 250_000)
                uAh < 800_000 -> 3_500_000
                else -> uAh - (if (scan) 1150 else 850) - (if (screen) 14_000 else 0) - random.nextInt(-150, 150)
            }
            val moving = spot == null
            if (moving != driving) yield("""{"link":"${if (moving) "on" else "off"}","address":"${car.address}","name":"Mi coche","t":$t}""")
            driving = moving
            val metres = if (moving) random.nextInt(300, 3000) else if (chance(0.25)) random.nextInt(0, 40) else null
            val battery = """"battery":{"at":${t * 1000},"level":80,"uAh":$uAh,"plugged":$plugged,"screen":$screen}"""
            val found = if (scan) "," + around(spot) else ""
            yield("""{"t":$t,${metres?.let { """"metres":$it,""" }.orEmpty()}$battery$found}""")
        }
    }

    private fun around(spot: Spot?): String {
        val nets = spot?.nets?.filter { chance(it.share) }
            ?: List(random.nextInt(3, 25)) { Net(if (chance(0.3)) "" else "Calle ${random.nextInt(1000, 9999)}", random.nextInt(-92, -60), 1.0) }
        val passing = spot?.let { random.nextInt(it.crowd / 2, it.crowd + 1) } ?: random.nextInt(2, 14)
        val gadgets = (mine + (spot?.gadgets?.toList() ?: listOf(car))).filter { chance(it.share) } +
            List(passing) { Gadget(null, "changing", 1.0, random.nextInt(-95, -65), listOf(0x4C, 0x75, null).random(random)) }
        val joined = spot?.takeIf { it.joins }?.let { """"joined":{"ssid":"\"${it.main}\"","bssid":"${it.nets[0].bssid}"},""" }.orEmpty()
        return """"wifi":{$joined"aps":[${nets.joinToString(",") { it.json() }}]},"ble":{"adverts":[${gadgets.joinToString(",") { it.json() }}]}"""
    }
}
