package uk.co.ekult.ping

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not again when the screen turns.
        if (savedInstanceState == null) openInvite(intent)
        // The app is always black, also when the phone uses the light theme.
        val bar = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bar, bar)
        setContent {
            MetroTheme {
                Surface(Modifier.fillMaxSize()) { PingScreen() }
            }
        }
    }

    /** Whatever the screen shows: this phone may also be sending. */
    override fun onResume() {
        super.onResume()
        PingService.resume(this, "opening the app")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openInvite(intent)
    }

    /** ping-metro://conectar?c=<code>&n=<name>, from instalar.html. */
    private fun openInvite(intent: Intent) {
        val link = intent.data?.takeIf { it.isHierarchical } ?: return
        inviteOf(link.getQueryParameter("c"), link.getQueryParameter("n"), link.getQueryParameter("v"))
            ?.let(Store.get(this)::invited)
    }
}

@Composable
private fun PingScreen() {
    val context = LocalContext.current
    val store = remember { Store.get(context) }
    val state by store.state.collectAsStateWithLifecycle()
    val invite = state.invite
    if (invite == null && state.role == Role.VIEW) {
        ViewerScreen(store, state)
        return
    }
    Column(
        Modifier
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (invite != null) {
            InviteScreen(store, invite)
            return@Column
        }
        when (state.role) {
            null -> {
                // Android offers to open the app right after installing it, without the link.
                Body("Si te han enviado un enlace, vuelve a esa página y toca «Conectar».", warning = true)
                Title("¿Para qué es este móvil?")
                BigButton("Enviar su ubicación") { store.setRole(Role.SEND) }
                BigButton("Ver la ubicación de otro") { store.setRole(Role.VIEW) }
            }
            Role.SEND -> {
                SenderScreen(store, state)
                if (!state.sendOnly) SmallButton("Cambiar a ver") { store.setRole(Role.VIEW) }
            }
            Role.VIEW -> Unit
        }
    }
}
