package uk.co.ekult.ping

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * One bar per hour: how much of it the phone was used or moved. No baseline = no reports.
 * White, to stand on a coloured tile.
 */
@Composable
fun HourBars(hours: List<Hour>) {
    HourBars(hours.map { if (it.reports == 0) null else it.active.toFloat() / it.reports }, "actividad")
}

/** The top of the scale, the same every day and for every phone so they can be compared. The moto g55 reads no more. */
private const val PEAK_SCALE_MG = 8_000f

/** The hardest shake of each hour, against the limit for a knock (the line). */
@Composable
fun PeakBars(hours: List<Int?>) {
    HourBars(hours.map { it?.div(PEAK_SCALE_MG) }, "movimiento", limit = KNOCK_G * 1000 / PEAK_SCALE_MG)
    Text("cada hora, de 0 a 8 g · línea: límite de golpe (${KNOCK_G.toInt()} g)", color = Color.White, fontSize = 16.sp)
}

/**
 * [parts] of the full height, one per hour; null = no reports. [what] they show is for the screen reader.
 * [limit]: height of a line across.
 */
@Composable
fun HourBars(parts: List<Float?>, what: String, limit: Float? = null) {
    val active = parts.indices.filter { (parts[it] ?: 0f) > 0f }
    val spoken = if (active.isEmpty()) "Sin $what" else "Con $what a las ${active.joinToString()} horas"
    Column(Modifier.padding(top = 12.dp).semantics { contentDescription = spoken }) {
        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            val slot = size.width / parts.size
            val width = slot * 0.75f
            val line = 3.dp.toPx()
            val room = size.height - line
            parts.forEachIndexed { i, part ->
                val left = i * slot + (slot - width) / 2
                if (part == null) return@forEachIndexed
                drawRect(Color.White.copy(alpha = 0.5f), Offset(left, room), Size(width, line))
                if (part > 0f) {
                    // At least a visible stub: one short use in an hour is a sign of life.
                    val height = room * part.coerceIn(0.15f, 1f)
                    drawRect(Color.White, Offset(left, room - height), Size(width, height))
                }
            }
            limit?.let {
                val y = room * (1 - it)
                drawLine(Metro.Amber, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("0", "6", "12", "18", "24").forEach { Text(it, color = Color.White, fontSize = 16.sp) }
        }
    }
}
