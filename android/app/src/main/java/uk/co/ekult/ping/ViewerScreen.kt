package uk.co.ekult.ping

import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val REFRESH_MS = 60_000L

/** The phone that looks at the reports of the others. */
@Composable
fun ViewerScreen(store: Store, state: PingState, onDay: (device: String) -> Unit) {
    if (state.readToken.isEmpty()) {
        ReadTokenSetup(store::setReadToken)
        return
    }
    var latest by remember { mutableStateOf<Latest?>(null) }
    var problem by remember { mutableStateOf<Fetched<Latest>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(refresh, state.readToken) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val answer = withContext(Dispatchers.IO) { fetchLatest(state.readToken) }
                if (answer is Fetched.Ok) latest = answer.data
                problem = answer.takeIf { it !is Fetched.Ok }
                delay(REFRESH_MS)
            }
        }
    }

    when (problem) {
        Fetched.BadToken -> {
            Title("Clave incorrecta")
            BigButton("Cambiar la clave") { store.setReadToken("") }
            return
        }
        Fetched.Failed -> Body("Sin conexión con el servidor. Los datos pueden ser antiguos.", warning = true)
        else -> Unit
    }
    val shown = latest
    when {
        shown == null -> if (problem == null) Title("Cargando…")
        shown.latest.isEmpty() -> Title("Todavía no hay datos")
        else -> shown.latest.forEach { item ->
            DeviceCard(item, shown.now) { onDay(item.device) }
            AlertSettings(item, store, state)
        }
    }
    SmallButton("Actualizar") { refresh++ }
}

/** Alerts about one phone at a time. */
@Composable
private fun AlertSettings(item: DeviceLatest, store: Store, state: PingState) {
    val context = LocalContext.current
    fun begin() {
        store.watch(item.device)
        AlertReceiver.start(context)
        if (!context.readAccess().battery) context.askToIgnoreBatteryOptimizations()
    }
    val request = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) {
            begin()
        } else {
            Toast.makeText(context, "Sin permiso de notificaciones no hay avisos", Toast.LENGTH_LONG).show()
        }
    }
    if (state.watched != item.device) {
        SmallButton("Avisarme de este móvil") {
            if (context.has(POST_NOTIFICATIONS)) begin() else request.launch(POST_NOTIFICATIONS)
        }
        return
    }
    Body("Avisos activados: sin datos, batería baja" + if (state.home == null) "." else " y fuera de casa.")
    val lat = item.position?.lat
    val lon = item.position?.lon
    if (lat != null && lon != null) {
        SmallButton(if (state.home == null) "Su casa es la ubicación actual" else "Cambiar su casa a la actual") {
            store.setHome(Point(lat, lon))
            AlertReceiver.start(context)
        }
    }
    SmallButton("Quitar los avisos") {
        store.watch(null)
        AlertReceiver.stop(context)
    }
}

@Composable
private fun ReadTokenSetup(onSave: (String) -> Unit) {
    var token by remember { mutableStateOf("") }
    Title("Ver ubicación")
    Body("Escribe la clave de lectura (PING_READ_TOKEN).")
    TokenField(token) { token = it }
    BigButton("Guardar", enabled = token.isNotEmpty()) { onSave(token) }
}

@Composable
private fun DeviceCard(item: DeviceLatest, now: Long, onDay: () -> Unit) {
    val context = LocalContext.current
    val report = item.report
    val position = item.position
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Title(item.device)
        val silence = now - report.at
        val silent = silence > SILENT_AFTER_SECS
        Body("Último aviso: ${agoText(silence)}", warning = silent)
        batteryText(report)?.let { Body(it, warning = (report.battery ?: 100) < LOW_BATTERY) }
        SmallButton("Ver el día", onClick = onDay)
        val lat = position?.lat
        val lon = position?.lon
        if (lat == null || lon == null) {
            Body("Sin ubicación")
            return@Column
        }
        val margin = position.accuracy?.let { " (±${it.roundToInt()} m)" }.orEmpty()
        Body("Ubicación: ${agoText(now - position.at)}$margin", warning = position.at != report.at)
        BigButton("Ver en el mapa") {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, mapUri(lat, lon, item.device).toUri()))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "No hay ninguna app de mapas", Toast.LENGTH_LONG).show()
            }
        }
    }
}
