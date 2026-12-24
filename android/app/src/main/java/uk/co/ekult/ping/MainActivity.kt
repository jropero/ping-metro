package uk.co.ekult.ping

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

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
    var day by rememberSaveable { mutableStateOf<String?>(null) }
    day?.let { device ->
        DayScreen(state.readToken, device) { day = null }
        return
    }
    Column(
        Modifier
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        when (state.role) {
            null -> {
                Title("¿Para qué es este móvil?")
                BigButton("Enviar su ubicación") { store.setRole(Role.SEND) }
                BigButton("Ver la ubicación de otro") { store.setRole(Role.VIEW) }
            }
            Role.SEND -> {
                SenderScreen(store, state)
                SmallButton("Cambiar a ver") { store.setRole(Role.VIEW) }
            }
            Role.VIEW -> {
                ViewerScreen(store, state) { day = it }
                SmallButton("Cambiar a enviar") { store.setRole(Role.SEND) }
            }
        }
    }
}
