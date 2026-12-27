package uk.co.ekult.ping

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opened by an installation link: says what is shared and with whom. Nothing happens until yes. */
@Composable
fun InviteScreen(store: Store, invite: Invite) {
    var busy by remember(invite) { mutableStateOf(false) }
    var problem by remember(invite) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Title("Compartir con ${invite.name}")
    Body("${invite.name} podrá ver:")
    Body("• dónde está este móvil\n• la batería y si está enchufado\n• los pasos, y si el móvil se mueve o recibe un golpe fuerte\n• a qué horas usas el móvil, pero no qué haces en él\n• datos técnicos de Ping, para arreglar fallos")
    Body("Los datos se borran a los 7 días. Verás una notificación, que puedes quitar. Para dejar de compartir, abre Ping y toca «Parar».")
    problem?.let { Body(it, warning = true) }
    BigButton(if (busy) "Conectando…" else "Sí, compartir", enabled = !busy) {
        busy = true
        problem = null
        scope.launch {
            val answer = withContext(Dispatchers.IO) { claim(store.inviteKey, invite.code) }
            busy = false
            when (answer) {
                is Claim.Ok -> store.claimed(invite, answer.device)
                Claim.Refused -> problem = "Este enlace ya no sirve. Pide otro a ${invite.name}."
                Claim.Failed -> problem = "No hay conexión. Prueba otra vez."
            }
        }
    }
    SmallButton("No, gracias") { if (!busy) store.dismissInvite() }
}
