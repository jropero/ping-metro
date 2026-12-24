package uk.co.ekult.ping

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val SPANISH: Locale = Locale.forLanguageTag("es-ES")
private val DATE = DateTimeFormatter.ofPattern("EEE d MMM", SPANISH)
private const val DAYS_KEPT = KEEP_SECS / 86_400
private val TIME = DateTimeFormatter.ofPattern("H:mm", SPANISH)

/** One day of one phone: the route on a map, then stops and gaps. */
@Composable
fun DayScreen(token: String, device: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var epochDay by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    val date = LocalDate.ofEpochDay(epochDay)
    var fetched by remember { mutableStateOf<Fetched<Day>?>(null) }
    var focus by remember { mutableStateOf<Point?>(null) }
    LaunchedEffect(token, device, epochDay) {
        fetched = null
        focus = null
        val zone = ZoneId.systemDefault()
        val from = date.atStartOfDay(zone).toEpochSecond()
        val to = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
        fetched = withContext(Dispatchers.IO) {
            when (val answer = fetchHistory(token, device, from, to)) {
                is Fetched.Ok -> Fetched.Ok(dayOf(answer.data, zone))
                Fetched.BadToken -> Fetched.BadToken
                Fetched.Failed -> Fetched.Failed
            }
        }
    }
    val day = (fetched as? Fetched.Ok)?.data

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onBack) { Text("Volver", fontSize = 18.sp) }
            OutlinedButton({ epochDay-- }, enabled = date > LocalDate.now().minusDays(DAYS_KEPT - 1)) { Text("‹", fontSize = 22.sp) }
            Text(date.format(DATE), Modifier.weight(1f), fontSize = 20.sp, textAlign = TextAlign.Center)
            OutlinedButton({ epochDay++ }, enabled = date < LocalDate.now()) { Text("›", fontSize = 22.sp) }
        }
        RouteMap(day, focus, Modifier.fillMaxWidth().weight(1f))
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(16.dp),
        ) {
            item {
                when {
                    fetched == null -> Body("Cargando…")
                    fetched == Fetched.BadToken -> Body("La clave no es correcta.", warning = true)
                    day == null -> Body("Sin conexión con el servidor.", warning = true)
                    day.route.isEmpty() -> Body("Ese día no hay ubicaciones.")
                    day.moments.none { it is Moment.Stop } -> Body("Sin paradas de más de 10 minutos.")
                }
                day?.activity?.let { ActivitySummary(it) }
                day?.steps?.let { Body("Pasos: $it") }
            }
            if (day != null) {
                val stops = day.moments.filterIsInstance<Moment.Stop>()
                items(day.moments) { moment ->
                    val times = "${clock(moment.from)}–${clock(moment.to)}"
                    val length = durationText(moment.to - moment.from)
                    val row = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    when (moment) {
                        is Moment.Stop -> Column(
                            row.clickable { focus = moment.center },
                            verticalArrangement = Arrangement.Center,
                        ) { Body("${stops.indexOf(moment) + 1}. $times · $length") }
                        is Moment.Gap -> Column(row, verticalArrangement = Arrangement.Center) {
                            Body("Sin avisos: $times · $length", warning = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivitySummary(activity: DayActivity) {
    Column(Modifier.padding(bottom = 12.dp)) {
        Body("Primer uso del móvil: ${activity.firstUse?.let(::clock) ?: "todavía no"}")
        Body("En pie: ${activity.up?.let(::clock) ?: "sin señales"}")
        activity.lastUse?.let { Body("Último uso: ${clock(it)}") }
        HourBars(activity.hours)
    }
}

private fun clock(at: Long): String =
    Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()).format(TIME)
