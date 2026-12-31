package uk.co.ekult.ping

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

private const val PLAY_STEP_MS = 300L
private const val MOVE_MS = 240
private const val LABELS = 9
private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
private val NETWORK = Color(0xFFA4C400)

/** From 0 (next to the phone) to 1 (hardly heard). Only a rough idea of the distance: walls count too. */
fun farness(dBm: Int) = ((-dBm - 40) / 55f).coerceIn(0.1f, 1f)

/** Always the same for each thing, as the direction is not known: networks on the left, Bluetooth on the right. */
fun angleOf(thing: Thing): Double {
    val spread = ((thing.id.hashCode() * -0x61c88647) ushr 8) / (1 shl 24).toDouble() - 0.5
    return (if (thing.wifi) PI else 0.0) + spread * PI * 0.92
}

private fun colorOf(thing: Thing) = when {
    thing.wifi -> NETWORK
    thing.companion -> Metro.Amber
    thing.lasting -> Color.White
    else -> Metro.Steel
}

/** What was around at a moment, with the day as a slider. */
@Composable
fun RadarPane(data: RadioReport, at: Long, onTime: (Long) -> Unit) {
    val scan = data.scans.nearest(at) ?: return
    val day = data.dateOf(scan.at)
    val scans = remember(data, day) { data.scansOf(day) }
    var picked by remember(data) { mutableStateOf<Thing?>(null) }
    var playing by remember(data) { mutableStateOf(false) }
    val go by rememberUpdatedState(onTime)
    val index = scans.indexOf(scan)
    if (playing) {
        LaunchedEffect(scan) {
            delay(PLAY_STEP_MS)
            if (index < scans.lastIndex) go(scans[index + 1].at) else playing = false
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(Instant.ofEpochSecond(scan.at).atZone(data.zone).format(CLOCK), fontSize = 36.sp, fontWeight = FontWeight.Light)
        Box(Modifier.size(20.dp).background(colorOf(scan.place)))
        Text(scan.place?.name ?: "de camino", fontSize = 24.sp, fontWeight = FontWeight.Light, maxLines = 1)
    }
    Radar(scan, picked) { picked = it }
    DaySlider(data, day, scan) {
        playing = false
        go(it)
    }
    Row(Modifier.fillMaxWidth()) {
        data.days.forEach { date ->
            val on = date == day
            Column(
                Modifier.weight(1f).tap(role = SemanticsRole.Tab) {
                    playing = false
                    // The same time of the other day, to compare.
                    data.scansOf(date).nearest(scan.at - day.startOf(data.zone) + date.startOf(data.zone))?.let { go(it.at) }
                }.semantics { selected = on }.background(if (on) Metro.Cobalt else Color.Transparent).heightIn(min = 52.dp),
                Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                Text(date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.forLanguageTag("es")), fontSize = 16.sp)
                Text("${date.dayOfMonth}", fontSize = 18.sp)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PlayerButton("‹", "Búsqueda anterior", Modifier.weight(1f)) { playing = false; scans.getOrNull(index - 1)?.let { go(it.at) } }
        PlayerButton(if (playing) "parar" else "ver el día", null, Modifier.weight(2f)) {
            if (!playing && index == scans.lastIndex) go(scans.first().at)
            playing = !playing
        }
        PlayerButton("›", "Búsqueda siguiente", Modifier.weight(1f)) { playing = false; scans.getOrNull(index + 1)?.let { go(it.at) } }
    }
    picked?.let { About(it, scan, data) } ?: Note("Toca un punto para saber qué es. Cerca del centro, señal más fuerte. La dirección no se conoce.")
}

@Composable
private fun PlayerButton(text: String, spoken: String?, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.tap(label = spoken, onClick = onClick).background(Metro.Bar).heightIn(min = 52.dp)
            .semantics { spoken?.let { contentDescription = it } },
        Alignment.Center,
    ) { Text(text, fontSize = 22.sp, textAlign = TextAlign.Center) }
}

@Composable
private fun About(thing: Thing, scan: Scan, data: RadioReport) {
    val what = when {
        thing.wifi -> "red Wi-Fi"
        thing.companion -> "bluetooth que va contigo"
        thing.lasting -> "bluetooth"
        else -> "bluetooth de paso"
    }
    val where = thing.places.entries.sortedByDescending { it.value }.map { it.key.name } +
        listOfNotNull("de camino".takeIf { thing.moving > 0 })
    Tile(
        what, thing.title, Modifier.fillMaxWidth(), Metro.Bar,
        detail = listOfNotNull(
            scan.signals[thing]?.let { "Señal: $it dBm" } ?: "Ahora no se ve",
            thing.maker?.takeIf { thing.name != null },
            if (thing.lasting) "En ${thing.scans} de ${data.scans.size} búsquedas: ${where.take(3).joinToString()}" else "Su dirección cambia sola: no se puede reconocer otro día",
            if (thing.scans > 1) "Desde ${thing.first.text(data.zone)} hasta ${thing.last.text(data.zone)}" else null,
        ).joinToString("\n"),
    )
}

/** The day coloured by place: drag anywhere on it. */
@Composable
private fun DaySlider(data: RadioReport, day: java.time.LocalDate, scan: Scan, onTime: (Long) -> Unit) {
    val go by rememberUpdatedState(onTime)
    Column {
        Canvas(
            Modifier.fillMaxWidth().height(52.dp).semantics { contentDescription = "Hora del día" }.pointerInput(data, day) {
                val scans = data.scansOf(day)
                fun pick(x: Float) {
                    val time = day.startOf(data.zone) + (x / size.width * DAY_SECS).toLong()
                    scans.nearest(time)?.let { go(it.at) }
                }
                awaitEachGesture {
                    // Consumed, so that the page does not turn.
                    val down = awaitFirstDown().also { it.consume() }
                    pick(down.position.x)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        pick(change.position.x)
                    }
                }
            },
        ) {
            dayStrip(data, day)
            val x = ((scan.at - day.startOf(data.zone)) / DAY_SECS).coerceIn(0f, 1f) * size.width
            val width = 4.dp.toPx()
            drawRect(Color.Black, Offset(x - width, 0f), Size(width * 2, size.height))
            drawRect(Color.White, Offset(x - width / 2, 0f), Size(width, size.height))
        }
        HourLabels()
    }
}

/** A change from one scan to the next. */
private class Step(val from: Scan?, val to: Scan) {
    val progress = Animatable(0f)
}

@Composable
private fun Radar(scan: Scan, picked: Thing?, onPick: (Thing?) -> Unit) {
    val last = remember { arrayOfNulls<Scan>(1) }
    val step = remember(scan) { Step(last[0], scan).also { last[0] = scan } }
    LaunchedEffect(step) { step.progress.animateTo(1f, tween(MOVE_MS)) }
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val style = LocalTextStyle.current.copy(fontSize = 15.sp, color = Color.White)

    fun spot(thing: Thing, dBm: Int, size: Size): Offset {
        val reach = farness(dBm) * (size.minDimension / 2 * 0.96f)
        val angle = angleOf(thing)
        return Offset(size.width / 2 + (reach * cos(angle)).toFloat(), size.height / 2 + (reach * sin(angle)).toFloat())
    }

    val counts = scan.signals.keys.groupingBy(::colorOf).eachCount()
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(1.05f)
            .semantics { contentDescription = "Radar: ${scan.signals.keys.count { it.wifi }} redes y ${scan.signals.keys.count { !it.wifi }} bluetooth" }
            .pointerInput(scan) {
                detectTapGestures { tap ->
                    val area = Size(size.width.toFloat(), size.height.toFloat())
                    onPick(
                        scan.signals.entries.map { (thing, dBm) -> thing to (spot(thing, dBm, area) - tap).getDistance() }
                            .filter { it.second < 32.dp.toPx() }.minByOrNull { it.second }?.first,
                    )
                }
            },
    ) {
        val t = step.progress.value
        val centre = Offset(size.width / 2, size.height / 2)
        val radius = size.minDimension / 2 * 0.96f
        listOf(1 / 3f, 2 / 3f, 1f).forEach { drawCircle(Color(0xFF3A3A3A), radius * it, centre, style = Stroke(1.dp.toPx())) }
        drawLine(Color(0xFF3A3A3A), centre.copy(y = centre.y - radius), centre.copy(y = centre.y + radius), 1.dp.toPx())
        drawText(measurer, "Wi-Fi", Offset(0f, 0f), style.copy(color = NETWORK, fontSize = 18.sp))
        measurer.measure("Bluetooth", style.copy(fontSize = 18.sp)).let { drawText(it, topLeft = Offset(size.width - it.size.width, 0f)) }
        drawCircle(colorOf(scan.place), 9.dp.toPx(), centre)

        val before = step.from?.signals.orEmpty()
        // The faint ones first, so that the ones that matter are on top.
        for (thing in (before.keys + scan.signals.keys).sortedBy { if (it.companion) 2 else if (it.lasting) 1 else 0 }) {
            val old = before[thing]
            val new = scan.signals[thing]
            val alpha = if (new == null) 1 - t else if (old == null) t else 1f
            if (alpha <= 0f) continue
            val to = spot(thing, new ?: old!!, size)
            val place = if (old != null && new != null) spot(thing, old, size).let { it + (to - it) * t } else to
            val half = (if (thing.companion) 8 else if (thing.lasting) 6 else 4).dp.toPx()
            if (thing.wifi) {
                drawRect(colorOf(thing), place - Offset(half, half), Size(half * 2, half * 2), alpha)
            } else {
                drawCircle(colorOf(thing), half, place, alpha)
            }
            if (thing == picked) drawCircle(Color.White, half + 6.dp.toPx(), place, style = Stroke(2.dp.toPx()))
        }

        // Names only where they fit, the picked one and the companions first.
        val taken = ArrayList<Rect>()
        scan.signals.entries.filter { it.key.name != null || it.key == picked }
            .sortedWith(compareBy({ it.key != picked }, { !it.key.companion }, { -it.value }))
            .forEach { (thing, dBm) ->
                if (taken.size >= LABELS) return@forEach
                val text = measurer.measure(thing.title.take(18), style, maxLines = 1)
                val dot = spot(thing, dBm, size)
                val left = (dot.x - text.size.width / 2).coerceIn(0f, size.width - text.size.width)
                val top = (dot.y + 8.dp.toPx()).coerceAtMost(size.height - text.size.height)
                val box = Rect(Offset(left, top), Size(text.size.width.toFloat(), text.size.height.toFloat()))
                if (taken.none { it.overlaps(box) }) {
                    taken += box
                    drawText(text, topLeft = box.topLeft, alpha = t)
                }
            }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(NETWORK to "redes", Metro.Amber to "contigo", Color.White to "fijos", Metro.Steel to "de paso").forEach { (color, what) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(12.dp)) { if (what == "redes") drawRect(color) else drawCircle(color) }
                Text("${counts[color] ?: 0} $what", fontSize = 16.sp)
            }
        }
    }
}
