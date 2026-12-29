package uk.co.ekult.ping

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val SPANISH: Locale = Locale.forLanguageTag("es-ES")
private val DATE = DateTimeFormatter.ofPattern("EEE d MMM", SPANISH)
private const val NO_ROUTE = "Ese día no hay ubicaciones."
private const val DAYS_KEPT = KEEP_SECS / 86_400
private val TIME = DateTimeFormatter.ofPattern("H:mm", SPANISH)

suspend fun loadDay(token: String, device: String, date: LocalDate): Fetched<Day> = withContext(Dispatchers.IO) {
    val zone = ZoneId.systemDefault()
    val from = date.atStartOfDay(zone).toEpochSecond()
    val to = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
    when (val answer = fetchHistory(token, device, from, to)) {
        is Fetched.Ok -> Fetched.Ok(dayOf(answer.data, zone))
        Fetched.BadToken -> Fetched.BadToken
        Fetched.Failed -> Fetched.Failed
    }
}

private suspend fun loadBaseline(token: String, device: String): Fetched<Baseline?> = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis() / 1000
    when (val answer = fetchHistory(token, device, now - KEEP_SECS, now + 1)) {
        is Fetched.Ok -> Fetched.Ok(baselineOf(answer.data, ZoneId.systemDefault()))
        Fetched.BadToken -> Fetched.BadToken
        Fetched.Failed -> Fetched.Failed
    }
}

/**
 * One day of one phone: activity, stops and gaps. The route's map takes their place when asked for.
 * [known] is shown until the server answers.
 */
@Composable
fun DayPane(
    token: String,
    device: String,
    date: LocalDate,
    known: Day?,
    refresh: Int,
    mapOpen: Boolean,
    onOpenMap: () -> Unit,
    onDate: (LocalDate) -> Unit,
) {
    var fetched by remember(device, date) { mutableStateOf<Fetched<Day>?>(known?.let { Fetched.Ok(it) }) }
    var focus by remember(device, date) { mutableStateOf<Point?>(null) }
    var settled by remember { mutableStateOf(false) }
    // Kept here so that the list is where it was after closing the map.
    val list = rememberLazyListState()
    LaunchedEffect(token, device, date, refresh) {
        val answer = loadDay(token, device, date)
        // A failed refresh does not take away what is on screen; the viewer already says so.
        if (answer is Fetched.Ok || fetched !is Fetched.Ok) fetched = answer
    }
    // Creating the map blocks for a moment: not while the page is still sliding in.
    LaunchedEffect(Unit) {
        delay(PIVOT_MS)
        settled = true
    }
    // Opened again from the bar, the map shows the whole route.
    LaunchedEffect(mapOpen) { if (!mapOpen) focus = null }
    val day = (fetched as? Fetched.Ok)?.data

    Column(Modifier.fillMaxSize()) {
        DateRow(date, onDate)
        if (mapOpen) {
            Box(Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp).background(Metro.Bar)) {
                when {
                    !settled -> Unit
                    fetched == null || !day?.route.isNullOrEmpty() -> RouteMap(day, focus, Modifier.fillMaxSize())
                    else -> Box(Modifier.padding(GUTTER)) {
                        if (day == null) Body("Sin conexión con el servidor.", warning = true) else Body(NO_ROUTE)
                    }
                }
            }
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            state = list,
            contentPadding = PaddingValues(GUTTER, 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                when {
                    fetched == null -> Body("Cargando…")
                    fetched == Fetched.BadToken -> Body("La clave no es correcta.", warning = true)
                    day == null -> Body("Sin conexión con el servidor.", warning = true)
                    else -> DaySummary(day)
                }
            }
            if (day != null) {
                val stops = day.moments.filterIsInstance<Moment.Stop>()
                items(day.moments) { moment ->
                    when (moment) {
                        is Moment.Stop -> MomentRow(moment, "${stops.indexOf(moment) + 1}", null) {
                            focus = moment.center
                            onOpenMap()
                        }
                        is Moment.Hit -> HitRow(moment)
                        is Moment.Gap -> MomentRow(moment, null, "sin avisos", null)
                    }
                }
                item {
                    when {
                        day.route.isEmpty() -> Body(NO_ROUTE)
                        stops.isEmpty() -> Body("Sin paradas de más de 10 minutos.")
                    }
                }
                item { BaselineBlock(token, device) }
            }
        }
    }
}

@Composable
private fun DateRow(date: LocalDate, onDate: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val name = when (date) {
        today -> "hoy"
        today.minusDays(1) -> "ayer"
        else -> date.format(DATE)
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = GUTTER, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton(-1, "Día anterior", date > today.minusDays(DAYS_KEPT - 1)) { onDate(date.minusDays(1)) }
        Text(name, Modifier.weight(1f), fontSize = 30.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center)
        RoundButton(1, "Día siguiente", date < today) { onDate(date.plusDays(1)) }
    }
}

@Composable
private fun RoundButton(direction: Int, spoken: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.alpha(if (enabled) 1f else 0.3f).tap(enabled, onClick = onClick)
            .size(48.dp).border(2.dp, Color.White, CircleShape).semantics { contentDescription = spoken },
        Alignment.Center,
    ) {
        Canvas(Modifier.size(9.dp, 18.dp)) {
            val tip = if (direction > 0) size.width else 0f
            val point = Offset(tip, size.height / 2)
            listOf(0f, size.height).forEach { y ->
                drawLine(Color.White, Offset(size.width - tip, y), point, 2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun DaySummary(day: Day) {
    val activity = day.activity
    if (activity == null && day.steps == null && day.motion == null) return
    Column(
        Modifier.fillMaxWidth().background(Metro.Cobalt).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (activity != null) {
            val first = activity.firstUse
            val last = activity.lastUse
            when {
                last == null -> Figure("uso del móvil", "todavía no", Modifier)
                first == null || first == last -> Figure("usó el móvil", clock(last), Modifier)
                else -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Figure("primera vez que usó el móvil", clock(first), Modifier.weight(1f))
                    Figure("última vez que usó el móvil", clock(last), Modifier.weight(1f))
                }
            }
        }
        Row {
            if (activity != null) Figure("en pie", activity.up?.let(::clock) ?: "sin señales", Modifier.weight(1f))
            day.steps?.let { Figure("pasos", "$it", Modifier.weight(1f)) }
        }
        val motion = day.motion
        if (motion == null) {
            Figure("movimiento", "sin medir", Modifier)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Figure("movimiento medio", preciseText(motion.average), Modifier.weight(1f))
                Figure("sacudida más fuerte", strengthText(motion.peak), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Figure("sacudidas de más de ${KNOCK_G.toInt()} g", "${motion.jolts}", Modifier.weight(1f))
                Figure("tiempo medido", durationText(motion.secs), Modifier.weight(1f))
            }
        }
        activity?.let { HourBars(it.hours) }
    }
}

/** Only when asked: it takes a week of reports. */
@Composable
private fun BaselineBlock(token: String, device: String) {
    var asked by remember(device) { mutableStateOf(0) }
    var answer by remember(device) { mutableStateOf<Fetched<Baseline?>?>(null) }
    LaunchedEffect(token, device, asked) {
        if (asked > 0) answer = loadBaseline(token, device)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SmallButton("Calcular el movimiento normal (7 días)") {
            answer = null
            asked++
        }
        val found = answer
        when {
            asked == 0 -> Unit
            found == null -> Body("Calculando…")
            found == Fetched.BadToken -> Body("La clave no es correcta.", warning = true)
            found !is Fetched.Ok -> Body("Sin conexión con el servidor.", warning = true)
            else -> found.data.let { if (it == null) Body("Aún no hay movimiento medido.") else BaselineFigures(it) }
        }
    }
}

@Composable
private fun BaselineFigures(baseline: Baseline) = Column(
    Modifier.fillMaxWidth().background(Metro.Cobalt).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    @Composable
    fun Pair(label: String, value: String, label2: String, value2: String) =
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Figure(label, value, Modifier.weight(1f))
            Figure(label2, value2, Modifier.weight(1f))
        }
    Pair("movimiento normal", preciseText(baseline.usualAverage), "movimiento alto", preciseText(baseline.highAverage))
    Pair("sacudida normal", strengthText(baseline.usualPeak), "sacudida alta", strengthText(baseline.highPeak))
    Pair("sacudida máxima", strengthText(baseline.maxPeak), "de más de ${KNOCK_G.toInt()} g", "${baseline.jolts}")
    Pair("días con datos", "${baseline.days}", "tiempo medido", durationText(baseline.secs))
    Text(
        "Mientras alguien lleva el móvil, de 5 en 5 minutos. «Alto»: solo 1 de cada 20 lo supera." +
            if (baseline.days < BASELINE_DAYS) " Aún son pocos días para fiarse." else "",
        color = Color.White, fontSize = 18.sp,
    )
}

@Composable
private fun Figure(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = Color.White, fontSize = 18.sp)
        Text(value, color = Color.White, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Light)
    }
}

/** A stop carries its number on the map; tapping it opens the map there. A gap has no place. */
@Composable
private fun MomentRow(moment: Moment, number: String?, note: String?, onClick: (() -> Unit)?) {
    val row = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    Row(
        if (onClick == null) row else row.tap(label = "Ver en el mapa", onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val square = Modifier.size(56.dp)
        Box(
            if (number == null) square.border(2.dp, Metro.Amber) else square.background(Metro.Cobalt),
            Alignment.Center,
        ) {
            Text(
                number ?: "?",
                color = if (number == null) Metro.Amber else Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Light,
            )
        }
        Column {
            Text("${clock(moment.from)} – ${clock(moment.to)}", fontSize = 26.sp, fontWeight = FontWeight.Light)
            Text(
                listOfNotNull(note, durationText(moment.to - moment.from)).joinToString(" · "),
                color = if (note == null) Metro.Muted else Metro.Amber,
                fontSize = 18.sp,
            )
        }
    }
}

@Composable
private fun HitRow(hit: Moment.Hit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(56.dp).background(Metro.Red), Alignment.Center) {
            Text("!", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Light)
        }
        Column {
            Text(clock(hit.from), fontSize = 26.sp, fontWeight = FontWeight.Light)
            Text(
                "golpe fuerte y después quieto · ${strengthText(hit.mg)}",
                color = Metro.Muted, fontSize = 18.sp,
            )
        }
    }
}

fun clock(at: Long): String =
    Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()).format(TIME)
