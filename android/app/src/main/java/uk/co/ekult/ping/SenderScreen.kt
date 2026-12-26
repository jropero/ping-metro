package uk.co.ekult.ping

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The phone whose position is shared. */
@Composable
fun SenderScreen(store: Store, state: PingState) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(context.readAccess()) }
    var visible by remember { mutableStateOf(context.canNotify()) }
    LifecycleResumeEffect(Unit) {
        access = context.readAccess()
        val before = visible
        visible = context.canNotify()
        if (visible && !before && store.state.value.enabled) PingService.start(context)
        onPauseOrDispose { }
    }
    if (state.startWhenReady) {
        val step = remember(access, visible) { context.pendingStep() }
        LaunchedEffect(step) {
            if (step == null) {
                store.setEnabled(true)
                PingService.start(context)
                return@LaunchedEffect
            }
            // So whoever helps on the phone knows what to say; not worth insisting for long.
            repeat(5) {
                if (withContext(Dispatchers.IO) { sendSetup(state.token, step) }) return@LaunchedEffect
                delay(5_000)
            }
        }
    }
    when {
        !visible && (state.enabled || access.complete) -> {
            Title("No se envía nada")
            Body("Las notificaciones de Ping están desactivadas. Actívalas para compartir la ubicación.", warning = true)
            BigButton("Activar las notificaciones") { context.openNotificationSettings() }
        }
        !access.complete -> AccessSteps(access) { access = context.readAccess() }
        state.enabled -> Running(
            state,
            onSendNow = { PingService.start(context) },
            onStop = {
                store.setEnabled(false)
                PingService.stop(context)
            },
        )
        state.sendOnly -> {
            Title("Parado")
            Body("No se está enviando nada.")
            BigButton("Empezar") {
                store.setEnabled(true)
                PingService.start(context)
            }
        }
        else -> Setup(state) { device, token ->
            store.configure(device, token)
            store.setEnabled(true)
            PingService.start(context)
        }
    }
}

@Composable
private fun AccessSteps(access: Access, onChange: () -> Unit) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(RequestMultiplePermissions()) { onChange() }
    Title("Permisos")
    when {
        !access.basic -> {
            Body(
                "Paso 1 de 3. Toca el botón azul. El móvil te hará unas preguntas:\n\n" +
                    "• Ubicación: deja «Precisa» y toca la primera opción, «Mientras…»\n" +
                    "• Actividad física: «Permitir»\n• Notificaciones: «Permitir»",
            )
            BigButton("Dar permisos") { request.launch(BASIC_PERMISSIONS) }
        }
        !access.background -> {
            Body("Paso 2 de 3. Toca el botón azul. En la pantalla siguiente elige «Permitir siempre» y vuelve atrás.")
            BigButton("Permitir siempre") { request.launch(arrayOf(ACCESS_BACKGROUND_LOCATION)) }
        }
        else -> {
            Body("Paso 3 de 3. Toca el botón azul y después «Permitir». Así funciona con la pantalla apagada.")
            BigButton("Permitir en segundo plano") { context.askToIgnoreBatteryOptimizations() }
        }
    }
    // Android stops asking after two refusals; then only the settings page works.
    SmallButton("Abrir los ajustes de la app") {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:${context.packageName}".toUri(),
            ),
        )
    }
}

@Composable
private fun Setup(state: PingState, onStart: (device: String, token: String) -> Unit) {
    var device by rememberSaveable { mutableStateOf(state.device) }
    // Not rememberSaveable: that would write the token to the saved instance state.
    var token by remember { mutableStateOf(state.token) }
    Title("Parado")
    Body("No se está enviando nada.")
    OutlinedTextField(
        value = device,
        onValueChange = { device = it.trim().lowercase() },
        label = { Text("Nombre del móvil (a-z, 0-9, -)") },
        isError = device.isNotEmpty() && !isValidDeviceName(device),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    TokenField(token) { token = it }
    BigButton("Empezar", enabled = isValidDeviceName(device) && token.isNotEmpty()) {
        onStart(device, token)
    }
}

@Composable
private fun Running(state: PingState, onSendNow: () -> Unit, onStop: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state) {
        while (true) {
            now = System.currentTimeMillis()
            delay(10_000)
        }
    }
    Title(if (state.problem == null) "Funcionando" else "Hay un problema")
    state.problem?.let { Body(it) }
    Body(
        if (state.lastSentAt == 0L) {
            "Todavía no se ha enviado nada."
        } else {
            val ago = DateUtils.getRelativeTimeSpanString(state.lastSentAt, now, DateUtils.MINUTE_IN_MILLIS)
            "Último envío: $ago" + if (state.lastHadPosition) "" else " (sin ubicación)"
        },
    )
    if (state.pending > 0) Body("Pendientes de enviar: ${state.pending}")
    Body("Móvil: ${state.device}")
    BigButton("Enviar ahora", onClick = onSendNow)
    val context = LocalContext.current
    var notice by remember { mutableStateOf(context.canNotify(SENDER_CHANNEL)) }
    LifecycleResumeEffect(Unit) {
        notice = context.canNotify(SENDER_CHANNEL)
        onPauseOrDispose { }
    }
    if (notice) {
        SmallButton("Quitar la notificación") { context.openChannelSettings(SENDER_CHANNEL) }
        Body("En la pantalla siguiente apaga «Ubicación compartida». Ping seguirá funcionando.")
    } else {
        Body("La notificación está quitada. Ping solo te avisará si tienes que hacer algo.")
        SmallButton("Volver a mostrarla") { context.openChannelSettings(SENDER_CHANNEL) }
    }
    SmallButton("Parar", onClick = onStop)
}
