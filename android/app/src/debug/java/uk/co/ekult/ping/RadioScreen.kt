package uk.co.ekult.ping

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val PAGES = listOf("resumen", "radar", "lugares")
private const val RADAR_PAGE = 1
private val SPANISH = Locale.forLanguageTag("es")
private val DAY = DateTimeFormatter.ofPattern("EEE d", SPANISH)
private val WHEN = DateTimeFormatter.ofPattern("EEE d, HH:mm", SPANISH)

/** One per place, the most usual first; from the ninth on they are repeated. */
private val PLACE_COLORS = listOf(0xFF1BA1E2, 0xFF60A917, 0xFFD80073, 0xFFFA6800, 0xFFAA00FF, 0xFFE3C800, 0xFF00ABA9, 0xFFA0522D).map(::Color)
private val MOVING = Color(0xFF6E6E6E)

fun colorOf(place: Place?) = place?.let { PLACE_COLORS[it.color % PLACE_COLORS.size] } ?: MOVING

private enum class Source(val title: String) { REAL(""), EXAMPLE("ejemplo"), DISGUISED("mis datos, ocultos") }

fun radioMenu(context: Context): List<Pair<String, () -> Unit>> = listOf(
    "redes y bluetooth" to { context.startActivity(Intent(context, RadioActivity::class.java)) },
    "página de prueba" to { context.startActivity(Intent(context, RadioTestActivity::class.java)) },
)

/** What [RadioProbe] has on this phone, names included. Debug builds only. */
class RadioActivity : RadioPage(listOf(Source.REAL))

/**
 * The same with invented data, or with the real scans in [Disguise]: it never shows a real name, so it can be
 * looked at and photographed while working on it. From the PC:
 * `adb shell am start -n uk.co.ekult.ping/.RadioTestActivity`.
 */
class RadioTestActivity : RadioPage(listOf(Source.EXAMPLE, Source.DISGUISED))

abstract class RadioPage internal constructor(private val sources: List<Any>) : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bar = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        enableEdgeToEdge(bar, bar)
        setContent {
            MetroTheme { Surface(Modifier.fillMaxSize()) { RadioScreen(sources.filterIsInstance<Source>()) } }
        }
    }
}

/** A file per hour, several at a time: a week is some 20 MB. Stops when the page is left. */
private suspend fun load(context: Context, source: Source): RadioReport = coroutineScope {
    val began = SystemClock.elapsedRealtime()
    val now = System.currentTimeMillis() / 1000
    val parts: List<() -> List<String>> = if (source == Source.EXAMPLE) {
        RadioExample(now).lines().onEach { ensureActive() }.chunked(12).map { { it } }.toList()
    } else {
        File(context.filesDir, "radio").listFiles().orEmpty()
            .filterNot { isExpired(it.name, now) }.sortedBy { it.name }.map { { it.readLines() } }
    }
    val made = SystemClock.elapsedRealtime()
    val lines = parts.map { part ->
        async(Dispatchers.Default) { part().mapNotNull { ensureActive(); RadioLine.of(it) } }
    }.awaitAll().flatten()
    val parsed = SystemClock.elapsedRealtime()
    val disguise = Disguise()
    val report = radioReport(
        lines.asSequence().onEach { ensureActive() }.map { if (source == Source.DISGUISED) disguise.of(it) else it },
    )
    Log.i(TAG, "radio page: ${report.scans.size} scans, made ${made - began} ms, parsed ${parsed - made}, understood ${SystemClock.elapsedRealtime() - parsed}")
    report
}

@Composable
private fun RadioScreen(sources: List<Source>) {
    val context = LocalContext.current
    var source by remember { mutableStateOf(sources.first()) }
    var report by remember { mutableStateOf<RadioReport?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    var at by remember { mutableStateOf<Long?>(null) }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    LaunchedEffect(refresh, source) {
        // Not before the first resume, or it would all be read twice.
        if (refresh == 0) return@LaunchedEffect
        loading = true
        val read = withContext(Dispatchers.Default) { runCatching { load(context, source) } }
        ensureActive()
        failed = read.isFailure
        read.onSuccess { report = it }
        loading = false
    }
    val pivot = rememberPivotState(PAGES.size)
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        LoadingDots(loading)
        if (sources.size > 1) {
            Tabs(sources.map { it.title.uppercase() }, sources.indexOf(source)) {
                source = sources[it]
                report = null
                at = null
            }
        }
        Pivot(pivot, PAGES, Modifier.weight(1f)) { page ->
            val data = report
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(GUTTER, 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    data == null -> Body(if (failed) "No se han podido leer los datos." else "Cargando…", failed)
                    data.scans.isEmpty() -> Body("Todavía no hay ninguna búsqueda.")
                    page == 0 -> Summary(data) { refresh++ }
                    page == RADAR_PAGE -> RadarPane(data, at ?: data.scans.last().at) { at = it }
                    else -> PlacesPane(data) {
                        at = it
                        pivot.go(RADAR_PAGE)
                    }
                }
            }
        }
    }
}

@Composable
fun Tabs(titles: List<String>, shown: Int, onPick: (Int) -> Unit) {
    Row(Modifier.padding(horizontal = GUTTER), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        titles.forEachIndexed { i, title ->
            Box(
                Modifier.tap(role = SemanticsRole.Tab) { onPick(i) }.semantics { selected = i == shown }.heightIn(min = 48.dp),
                Alignment.CenterStart,
            ) { Text(title, color = if (i == shown) Color.White else Metro.Muted, fontSize = 18.sp) }
        }
    }
}

@Composable
private fun Summary(data: RadioReport, onRefresh: () -> Unit) {
    val wide = Modifier.fillMaxWidth()
    val fixed = data.things.count { !it.wifi && it.lasting }
    Tile(
        "desde ${data.scans.first().at.text(data.zone)}",
        if (data.places.size == 1) "1 lugar" else "${data.places.size} lugares", wide,
        detail = "${data.scans.size} búsquedas\n${data.things.count { it.wifi }} redes · $fixed bluetooth reconocibles",
    )
    data.problem?.let { Body("La última búsqueda falló. $it", warning = true) }
    findings(data).forEach { Tile(it.label, it.value, wide, Metro.Bar, detail = it.detail) }
    if (data.links.isNotEmpty()) {
        Heading("se conectaron al móvil")
        data.links.groupBy { it.name }.forEach { (name, links) ->
            Entry(name, "${links.count { it.on }} veces · última: ${links.first().at.text(data.zone)}")
        }
    }
    SmallButton("Actualizar", onRefresh)
}

/** The week at a glance, a line per day, and what there is in each place. [onTime]: see that moment in the radar. */
@Composable
private fun PlacesPane(data: RadioReport, onTime: (Long) -> Unit) {
    var open by remember(data) { mutableStateOf<Place?>(null) }
    Note("Cada color es un lugar. Toca una hora para verla en el radar.")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        data.days.asReversed().forEach { day ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(day.format(DAY), Modifier.width(64.dp), fontSize = 18.sp)
                Canvas(
                    Modifier.weight(1f).height(32.dp).pointerInput(data, day) {
                        detectTapGestures { tap ->
                            val time = day.startOf(data.zone) + (tap.x / size.width * DAY_SECS).toLong()
                            data.scansOf(day).nearest(time)?.let { onTime(it.at) }
                        }
                    },
                ) { dayStrip(data, day) }
            }
        }
        Row {
            Box(Modifier.width(64.dp))
            HourLabels(Modifier.weight(1f))
        }
    }
    data.places.forEach { place ->
        val hours = data.hoursIn(place)
        val visits = data.stays.count { it.place == place }
        Column(Modifier.fillMaxWidth().tap(label = "Ver qué hay") { open = place.takeIf { open != place } }.padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(24.dp).background(colorOf(place)))
                Text(place.name, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Light)
            }
            val usual = data.usualTimes(place)?.let { (from, to) -> "\nSuele ser de ${clock(from)} a ${clock(to)}" }.orEmpty()
            val long = if (hours < 1) "${(hours * 60).toInt()} min" else "${"%.0f".format(hours)} h"
            Note("$long en $visits ${if (visits == 1) "visita" else "visitas"}$usual")
            if (open == place) {
                Usual("redes", data.usualIn(place, wifi = true))
                Usual("bluetooth que siempre está ahí", data.usualIn(place, wifi = false))
                Note("Y unos ${data.crowdIn(place).toInt()} aparatos de paso en cada búsqueda.")
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(24.dp).background(MOVING))
        Text("de camino", fontSize = 26.sp, fontWeight = FontWeight.Light)
    }
}

private const val USUAL_SHOWN = 8

@Composable
private fun Usual(title: String, things: List<Pair<Thing, Double>>) {
    if (things.isEmpty()) return
    val (named, unnamed) = things.partition { it.first.name != null }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Heading(title)
        named.take(USUAL_SHOWN).forEach { (thing, share) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(thing.title, Modifier.weight(1f), fontSize = 20.sp, maxLines = 1)
                Canvas(Modifier.width(96.dp).height(8.dp)) {
                    drawRect(Metro.Bar)
                    drawRect(Color.White, size = Size(size.width * share.toFloat(), size.height))
                }
            }
        }
        val more = (named.size - USUAL_SHOWN).coerceAtLeast(0)
        val rest = listOfNotNull("$more más".takeIf { more > 0 }, "${unnamed.size} sin nombre".takeIf { unnamed.isNotEmpty() })
        if (rest.isNotEmpty()) Note("Y " + rest.joinToString(" y ") + ".")
    }
}

const val DAY_SECS = 86_400f

fun LocalDate.startOf(zone: ZoneId) = atStartOfDay(zone).toEpochSecond()

fun RadioReport.scansOf(day: LocalDate) = scans.filter { dateOf(it.at) == day }

/** A day from 0 to 24 h, coloured by place. Dark where nothing is known. */
fun DrawScope.dayStrip(data: RadioReport, day: LocalDate) {
    drawRect(Metro.Bar)
    val start = day.startOf(data.zone)
    for (stay in data.stays) {
        val from = ((stay.from - start) / DAY_SECS).coerceIn(0f, 1f) * size.width
        val to = ((stay.to - start) / DAY_SECS).coerceIn(0f, 1f) * size.width
        if (to > from) drawRect(colorOf(stay.place), Offset(from, 0f), Size(to - from, size.height))
    }
}

@Composable
fun HourLabels(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("0", "6", "12", "18", "24").forEach { Text(it, color = Metro.Muted, fontSize = 16.sp) }
    }
}

@Composable
private fun Entry(title: String, detail: String) = Column {
    Text(title, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Light)
    Note(detail)
}

@Composable
private fun Heading(text: String) = Text(text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)

@Composable
fun Note(text: String) = Text(text, color = Metro.Muted, fontSize = 18.sp, lineHeight = 24.sp)

private fun clock(minute: Int) = "%d:%02d".format(minute / 60, minute % 60)

fun Long.text(zone: ZoneId): String = Instant.ofEpochSecond(this).atZone(zone).format(WHEN)
