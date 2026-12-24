package uk.co.ekult.ping

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { PingScreen() }
            }
        }
    }
}

@Composable
private fun PingScreen() {
    val context = LocalContext.current
    val store = remember { Store.get(context) }
    val state by store.state.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(context.readAccess()) }
    LifecycleResumeEffect(Unit) {
        access = context.readAccess()
        onPauseOrDispose { }
    }

    Column(
        Modifier
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        when {
            !access.complete -> AccessSteps(access) { access = context.readAccess() }
            state.enabled -> Running(
                state,
                onSendNow = { PingService.start(context) },
                onStop = {
                    store.setEnabled(false)
                    PingService.stop(context)
                },
            )
            else -> Setup(state) { device, token ->
                store.configure(device, token)
                store.setEnabled(true)
                PingService.start(context)
            }
        }
    }
}

@SuppressLint("BatteryLife") // sideloaded, and the whole point of the app is to run all day
@Composable
private fun AccessSteps(access: Access, onChange: () -> Unit) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(RequestMultiplePermissions()) { onChange() }
    Title("Permisos")
    when {
        !access.basic -> {
            Body("1 de 3. Permite la ubicación precisa, la actividad física (pasos) y las notificaciones.")
            BigButton("Dar permisos") { request.launch(BASIC_PERMISSIONS) }
        }
        !access.background -> {
            Body("2 de 3. En la pantalla siguiente elige «Permitir siempre».")
            BigButton("Permitir siempre") { request.launch(arrayOf(ACCESS_BACKGROUND_LOCATION)) }
        }
        else -> {
            Body("3 de 3. Permite que la app funcione con la pantalla apagada.")
            BigButton("Permitir en segundo plano") {
                context.startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        "package:${context.packageName}".toUri(),
                    ),
                )
            }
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
    OutlinedTextField(
        value = token,
        onValueChange = { token = it.trim() },
        label = { Text("Clave") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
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
    SmallButton("Parar", onClick = onStop)
}

@Composable
private fun Title(text: String) = Text(text, fontSize = 40.sp, lineHeight = 46.sp)

@Composable
private fun Body(text: String) = Text(text, fontSize = 22.sp, lineHeight = 30.sp)

@Composable
private fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 72.dp), enabled = enabled) {
        Text(text, fontSize = 22.sp)
    }
}

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(text, fontSize = 18.sp)
    }
}
