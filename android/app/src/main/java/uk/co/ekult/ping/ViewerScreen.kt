package uk.co.ekult.ping

import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val REFRESH_MS = 60_000L
/** While a phone is being set up: someone may be helping over the phone. */
private const val SETUP_REFRESH_MS = 10_000L
private const val TICK_MS = 10_000L
private val PAGES = listOf("ahora", "día", "avisos")
private const val DAY_PAGE = 1

/** The server's answer and when it came, to keep its clock running while there is no connection. */
private class Received(val latest: Latest, val at: Long = SystemClock.elapsedRealtime())

private data class Today(val device: String, val date: LocalDate, val day: Day)

/** The phone that looks at the reports of the others. */
@Composable
fun ViewerScreen(store: Store, state: PingState) {
    if (state.readToken.isEmpty()) {
        Setup(store) { ReadTokenSetup(store::setReadToken) }
        return
    }
    var received by remember { mutableStateOf<Received?>(null) }
    var today by remember { mutableStateOf<Today?>(null) }
    var problem by remember { mutableStateOf<Fetched<Latest>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var epochDay by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    var elapsed by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    fun pick(items: List<DeviceLatest>) =
        items.find { it.device == chosen } ?: items.find { it.device in state.watched } ?: items.firstOrNull()

    LaunchedEffect(refresh, state.readToken, chosen) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    loading = true
                    val answer = withContext(Dispatchers.IO) { fetchLatest(state.readToken) }
                    if (answer is Fetched.Ok) {
                        received = Received(answer.data)
                        elapsed = SystemClock.elapsedRealtime()
                        pick(answer.data.latest)?.device?.let { device ->
                            val date = LocalDate.now()
                            val day = loadDay(state.readToken, device, date)
                            if (day is Fetched.Ok) today = Today(device, date, day.data)
                        }
                    }
                    problem = answer.takeIf { it !is Fetched.Ok }
                    loading = false
                    delay(if (received?.latest?.setup.isNullOrEmpty()) REFRESH_MS else SETUP_REFRESH_MS)
                }
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                elapsed = SystemClock.elapsedRealtime()
                delay(TICK_MS)
            }
        }
    }

    if (problem == Fetched.BadToken) {
        Setup(store) {
            Title("Clave incorrecta")
            BigButton("Cambiar la clave") { store.setReadToken("") }
        }
        return
    }

    val context = LocalContext.current
    val pivot = rememberPivotState(PAGES.size)
    var menu by remember { mutableStateOf(false) }
    var mapOpen by remember { mutableStateOf(false) }
    val onDay = pivot.page == DAY_PAGE
    val dayShown = pivot.shown.mod(PAGES.size) == DAY_PAGE
    // The day page always starts with the list, also after leaving the app.
    LifecycleStartEffect(Unit) { onStopOrDispose { mapOpen = false } }
    LaunchedEffect(onDay, dayShown) { if (!onDay && !dayShown) mapOpen = false }
    val data = received
    val item = data?.let { pick(it.latest.latest) }
    val now = data?.let { it.latest.now + (elapsed - it.at).coerceAtLeast(0) / 1000 } ?: 0
    val position = item?.position?.point()
    val todayOfItem = today?.takeIf { it.device == item?.device && it.date == LocalDate.now() }?.day
    BackHandler(pivot.page != 0) { pivot.go(0) }
    BackHandler(mapOpen && onDay) { mapOpen = false }
    BackHandler(menu) { menu = false }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        LoadingDots(loading)
        NotificationsOff(state)
        data?.latest?.setup?.forEach {
            Tile(
                "instalando Ping en ${it.device}", missingText(it.step),
                Modifier.padding(GUTTER, 12.dp).fillMaxWidth(), Metro.Steel, detail = agoText(now - it.at),
            )
        }
        data?.let { Devices(it.latest.latest, item) { device -> chosen = device } }
        Box(Modifier.weight(1f)) {
            Pivot(pivot, PAGES, Modifier.fillMaxSize()) { page ->
                when {
                    data == null -> Pane { Body(if (problem == null) "Cargando…" else "Sin conexión con el servidor.", problem != null) }
                    item == null -> Pane { Body("Todavía no hay datos.") }
                    page == 0 -> NowPane(
                        item, now, state, todayOfItem,
                        alerts = alertsOf(
                            item, now,
                            homes = state.homes[item.device].orEmpty(),
                            before = store.activeAlerts(item.device),
                            silentMinutes = state.silentMinutes(item.device),
                        ) + (store.activeAlerts(item.device) intersect USE_ALERTS),
                        offline = problem != null,
                        onSeen = { knock ->
                            store.knockSeen(item.device, knock)
                            AlertReceiver.cancelKnock(context, item.device)
                        },
                        onDay = {
                            epochDay = LocalDate.now().toEpochDay()
                            pivot.go(DAY_PAGE)
                        },
                        onMap = { if (position != null) context.openMap(position, item.device) },
                    )
                    page == DAY_PAGE -> LocalDate.ofEpochDay(epochDay).let { date ->
                        DayPane(
                            state.readToken, item.device, date,
                            known = todayOfItem.takeIf { date == LocalDate.now() },
                            refresh = refresh,
                            mapOpen = mapOpen,
                            onOpenMap = { mapOpen = true },
                            onDate = { epochDay = it.toEpochDay() },
                        )
                    }
                    else -> AlertsPane(item, store, state)
                }
            }
            if (menu) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { menu = false } })
            BarMenu(
                menu, Modifier.align(Alignment.BottomCenter),
                radioMenu(context) + ("cambiar a enviar" to { store.setRole(Role.SEND) }),
            )
        }
        AppBar(
            listOf(
                BarAction(R.drawable.ic_refresh, "actualizar") { refresh++ },
                if (mapOpen && onDay) {
                    BarAction(R.drawable.ic_list, "lista") { mapOpen = false }
                } else {
                    BarAction(R.drawable.ic_pin, "mapa", enabled = item != null) {
                        if (!onDay) {
                            epochDay = LocalDate.now().toEpochDay()
                            pivot.go(DAY_PAGE)
                        }
                        mapOpen = true
                    }
                },
            ),
            onMore = { menu = !menu },
        )
    }
}

/** On every page: without notifications there are no alerts, and this phone does not send either. */
@Composable
private fun NotificationsOff(state: PingState) {
    val context = LocalContext.current
    var alerts by remember { mutableStateOf(true) }
    var sender by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        alerts = context.canNotify(ALERT_CHANNEL)
        sender = context.canNotify()
        onPauseOrDispose { }
    }
    val lost = listOfNotNull(
        "No verás ningún aviso.".takeIf { !alerts && state.watched.isNotEmpty() },
        "Este móvil no envía su ubicación.".takeIf { !sender && state.enabled },
    )
    if (lost.isEmpty()) return
    Tile(
        "notificaciones", "desactivadas",
        Modifier.padding(GUTTER, 12.dp).fillMaxWidth()
            .tap(label = "Activar las notificaciones") { context.openNotificationSettings() },
        Metro.Amber, Color.Black,
        detail = (lost + "Toca para activarlas.").joinToString(" "),
    )
}

/** Which phone is shown; with more than one, tapping a name changes to it. */
@Composable
private fun Devices(items: List<DeviceLatest>, shown: DeviceLatest?, onPick: (String) -> Unit) {
    Row(Modifier.padding(horizontal = GUTTER), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        items.forEach { item ->
            val on = item.device == shown?.device
            val tab = Modifier.tap(role = SemanticsRole.Tab) { onPick(item.device) }
                .semantics { selected = on }.heightIn(min = 48.dp)
            Box(if (items.size > 1) tab else Modifier.padding(top = 12.dp), Alignment.CenterStart) {
                Text(item.device.uppercase(), color = if (on) Color.White else Metro.Muted, fontSize = 18.sp)
            }
        }
    }
}

@Composable
private fun Pane(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(GUTTER, 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun NowPane(
    item: DeviceLatest,
    now: Long,
    state: PingState,
    today: Day?,
    alerts: Set<Alert>,
    offline: Boolean,
    onSeen: (Knock) -> Unit,
    onDay: () -> Unit,
    onMap: () -> Unit,
) = Pane {
    val ago = agoText(now - item.report.at)
    val wide = Modifier.fillMaxWidth()
    // Above everything until dismissed; it stays on the day page.
    item.knockToTell(state.knockCeiling(item.device))?.takeIf { it.at > (state.seenKnocks[item.device] ?: 0) }?.let { knock ->
        Tile(
            "golpe fuerte", agoText(now - knock.at), wide.tap(label = "Ver el día", onClick = onDay), Metro.Red, large = true,
            detail = knockText(knock, clock(knock.at)),
        )
        SmallButton("Ya lo sé, quitar") { onSeen(knock) }
    }
    when {
        // Our own connection: it says nothing about the other phone.
        offline -> Tile(
            "último aviso", ago, wide, Metro.Steel, large = true,
            detail = "Sin conexión con el servidor. Los datos pueden ser antiguos.",
        )
        Alert.SILENT in alerts -> Tile(
            "último aviso", ago, wide, Metro.Red, large = true,
            detail = "El móvil puede estar apagado, sin conexión o con las notificaciones de Ping desactivadas.",
        )
        else -> Tile("último aviso", ago, wide, large = true)
    }
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val half = Modifier.weight(1f).fillMaxHeight().heightIn(min = 160.dp)
        val low = Alert.LOW_BATTERY in alerts
        Tile(
            "batería", item.report.battery?.let { "$it %" } ?: "–", half,
            if (low) Metro.Red else Metro.Cobalt, large = true,
            detail = if (item.report.onCharger) "enchufado" else null,
        )
        PlaceTile(item, now, state, Alert.AWAY in alerts, half, onMap)
    }
    TodayTile(today, now, alerts.any { it in USE_ALERTS }, wide.tap(label = "Ver el día", onClick = onDay))
    MotionTile(today, wide.tap(label = "Ver el día", onClick = onDay))
}

@Composable
private fun PlaceTile(
    item: DeviceLatest, now: Long, state: PingState, away: Boolean, modifier: Modifier, onMap: () -> Unit,
) {
    val homes = state.homes[item.device].orEmpty()
    val position = item.position
    if (position?.point() == null) {
        Tile("ubicación", "sin datos", modifier, Metro.Steel)
        return
    }
    val margin = position.accuracy?.let { " · ±${it.roundToInt()} m" }.orEmpty()
    val ago = agoText(now - position.at)
    val tapped = modifier.tap(label = "Ver en el mapa", onClick = onMap)
    when {
        homes.isEmpty() -> Tile("ubicación", ago, tapped, detail = margin.removePrefix(" · "))
        away -> Tile("el móvil está", "fuera de casa", tapped, Metro.Amber, Color.Black, detail = ago + margin)
        else -> {
            val which = position.point()?.takeIf { homes.size > 1 }?.let { homeAt(homes, it) }
            Tile("el móvil está", if (which == null) "en casa" else "en casa ${which + 1}", tapped, detail = ago + margin)
        }
    }
}

@Composable
private fun TodayTile(today: Day?, now: Long, quiet: Boolean, modifier: Modifier) {
    val activity = today?.activity
    if (activity == null) {
        Tile("uso del móvil hoy", if (today == null) "…" else "sin datos", modifier)
        return
    }
    val detail = listOfNotNull(
        activity.firstUse?.takeIf { it != activity.lastUse }?.let { "primera vez ${clock(it)}" },
        activity.up?.let { "en pie ${clock(it)}" },
        today.steps?.let { "$it pasos" },
    ).joinToString(" · ")
    Tile(
        "última vez que usó el móvil hoy", activity.lastUse?.let { agoText(now - it) } ?: "todavía no", modifier,
        if (quiet) Metro.Red else Metro.Cobalt,
        detail = detail.ifEmpty { null },
    ) { HourBars(activity.hours) }
}

/** Always there: without it, "not measured" would look like a fault. */
@Composable
private fun MotionTile(today: Day?, modifier: Modifier) {
    val motion = today?.motion
    if (motion == null) {
        Tile(
            "sacudida máxima hoy", if (today == null) "…" else "sin medir", modifier,
            detail = if (today == null) null else "Solo se mide mientras alguien lleva el móvil.",
        )
        return
    }
    Tile(
        "sacudida máxima hoy", strengthText(motion.peak), modifier,
        detail = "${motion.jolts} de más de ${KNOCK_G.toInt()} g · movimiento medio ${preciseText(motion.average)} · " +
            "medido ${durationText(motion.secs)}",
    ) { PeakBars(today.peakHours) }
}

/** Alerts about one phone at a time. */
@Composable
private fun AlertsPane(item: DeviceLatest, store: Store, state: PingState) = Pane {
    val context = LocalContext.current
    fun begin() {
        store.watch(item.device, true)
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
    val watched = item.device in state.watched
    MetroSwitch("avisarme de este móvil", watched) { on ->
        when {
            !on -> {
                store.watch(item.device, false)
                AlertReceiver.stop(context, item.device, others = (state.watched - item.device).isNotEmpty())
            }
            context.has(POST_NOTIFICATIONS) -> begin()
            else -> request.launch(POST_NOTIFICATIONS)
        }
    }
    if (!watched) {
        Body("Recibirás un aviso si deja de enviar datos, si le queda poca batería, si sale de casa o si nadie lo usa durante mucho tiempo.")
        Body("Puedes activarlos para varios móviles a la vez.")
        Homes(item, store, state)
        return@Pane
    }
    val homeless = state.homes[item.device].isNullOrEmpty()
    AlertRow("sin datos", "Si deja de enviar durante un tiempo.")
    val silent = state.silentMinutes(item.device)
    fun silent(minutes: Int?) = minutes?.let {
        {
            store.setSilentMinutes(item.device, it)
            AlertReceiver.start(context)
        }
    }
    Stepper(
        "sin enviar durante más de", durationText(silent * 60L),
        less = silent(SILENT_CHOICES.lastOrNull { it < silent }), more = silent(SILENT_CHOICES.firstOrNull { it > silent }),
    )
    AlertRow(
        "golpe fuerte (en pruebas)",
        "Si recibe un golpe más fuerte de lo normal y después se queda quieto. " + when (val usual = item.usualShake) {
            null -> "Aún no se sabe qué es lo normal en este móvil: avisa de todos."
            else -> "Lo normal en este móvil: hasta ${strengthText(usual)}."
        },
    )
    val ceiling = state.knockCeiling(item.device)
    fun ceiling(new: Int) = new.takeIf { it in CEILING_CHOICES }?.let {
        {
            store.setKnockCeiling(item.device, it)
            AlertReceiver.start(context)
        }
    }
    Stepper(
        "avisar siempre de golpes desde", if (ceiling == CEILING_CHOICES.first) "$ceiling g (todos)" else "$ceiling g",
        less = ceiling(ceiling - 1), more = ceiling(ceiling + 1),
    )
    AlertRow("batería baja", "Si baja del $LOW_BATTERY % y no está enchufado.")
    val awayOn = item.device !in state.awayMuted
    MetroSwitch("avisarme si está fuera de casa", awayOn) {
        store.setAwayAlert(item.device, it)
        AlertReceiver.start(context)
    }
    if (awayOn) Body(if (homeless) "Falta decir dónde está su casa." else "Si el móvil no está en ninguna de sus casas.", warning = homeless)
    val limits = state.useLimits[item.device] ?: UseLimits()
    fun change(new: UseLimits) {
        store.setUseLimits(item.device, new)
        AlertReceiver.start(context)
    }
    MetroSwitch("avisarme si nadie usa el móvil", limits.on) { change(limits.copy(on = it)) }
    if (limits.on) {
        Stepper(
            "sin usar por la mañana, a las", timeText(limits.morning),
            less = (limits.morning - MORNING_STEP).takeIf { it in MORNING_CHOICES }?.let { { change(limits.copy(morning = it)) } },
            more = (limits.morning + MORNING_STEP).takeIf { it in MORNING_CHOICES }?.let { { change(limits.copy(morning = it)) } },
        )
        Stepper(
            "sin usar durante el día", "${limits.idleHours} horas",
            less = (limits.idleHours - 1).takeIf { it in IDLE_CHOICES }?.let { { change(limits.copy(idleHours = it)) } },
            more = (limits.idleHours + 1).takeIf { it in IDLE_CHOICES }?.let { { change(limits.copy(idleHours = it)) } },
        )
        Body("Cuenta como uso desbloquearlo, moverlo, andar con él o enchufarlo. Un aviso no significa que pase algo: puede no llevarlo encima.")
    }
    MetroSwitch("avisarme si se queda parado fuera de casa (en pruebas)", limits.stoppedOut) { change(limits.copy(stoppedOut = it)) }
    if (limits.stoppedOut) {
        Body(
            if (homeless) "Falta decir dónde está su casa."
            else "Si está fuera y nadie usa ni mueve el móvil en $STOPPED_OUT_MINUTES minutos. También pasa en una cafetería o de visita.",
            warning = homeless,
        )
    }
    item.report.version?.let { Body("Versión de Ping en ese móvil: $it") }
    Homes(item, store, state)
}

/** Each phone has its own homes, added while it is there. */
@Composable
private fun Homes(item: DeviceLatest, store: Store, state: PingState) {
    val context = LocalContext.current
    val homes = state.homes[item.device].orEmpty()
    val here = item.position?.point()
    val at = here?.let { homeAt(homes, it) }
    fun set(new: List<Point>) {
        store.setHomes(item.device, new)
        if (item.device in state.watched) AlertReceiver.start(context)
    }
    homes.forEachIndexed { i, home ->
        AlertRow("casa ${i + 1}", if (at == i) "El móvil está aquí ahora." else "El móvil no está aquí ahora.")
        SmallButton("Quitar la casa ${i + 1}") { set(homes - home) }
    }
    if (homes.size >= MAX_HOMES) return
    when {
        here == null -> Body("Para añadir una casa hace falta una ubicación del móvil.")
        // The same place twice would be no second home.
        at != null -> Body("Para añadir otra casa, hazlo cuando el móvil esté allí.")
        else -> SmallButton(if (homes.isEmpty()) "Su casa es la ubicación actual" else "Añadir la ubicación actual como casa 2") {
            set(homes + here)
        }
    }
}

/** [less] and [more] are null at the ends. */
@Composable
private fun Stepper(name: String, value: String, less: (() -> Unit)?, more: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Metro.Muted, fontSize = 18.sp, lineHeight = 24.sp)
            Text(value, fontSize = 28.sp, fontWeight = FontWeight.Light)
        }
        listOf(Triple("−", "menos", less), Triple("+", "más", more)).forEach { (sign, label, action) ->
            Box(
                Modifier.size(60.dp).alpha(if (action == null) 0.4f else 1f)
                    .tap(action != null, label = label) { action?.invoke() }.border(2.dp, Color.White),
                Alignment.Center,
            ) { Text(sign, fontSize = 28.sp) }
        }
    }
}

@Composable
private fun AlertRow(name: String, text: String, warning: Boolean = false) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(name, fontSize = 28.sp, fontWeight = FontWeight.Light)
        Text(text, color = if (warning) Metro.Amber else Metro.Muted, fontSize = 18.sp, lineHeight = 24.sp)
    }
}

/** Before there is anything to show. */
@Composable
private fun Setup(store: Store, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        content()
        SmallButton("Cambiar a enviar") { store.setRole(Role.SEND) }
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

private fun StoredReport.point(): Point? = if (lat != null && lon != null) Point(lat, lon) else null

private fun Context.openMap(at: Point, label: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, mapUri(at.lat, at.lon, label).toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No hay ninguna app de mapas", Toast.LENGTH_LONG).show()
    }
}
