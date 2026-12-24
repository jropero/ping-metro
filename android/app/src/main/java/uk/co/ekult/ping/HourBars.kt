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
    val active = hours.indices.filter { hours[it].active > 0 }
    val spoken = if (active.isEmpty()) "Sin actividad" else "Actividad a las ${active.joinToString()} horas"
    Column(Modifier.padding(top = 12.dp).semantics { contentDescription = spoken }) {
        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            val slot = size.width / hours.size
            val width = slot * 0.75f
            val line = 3.dp.toPx()
            val room = size.height - line
            hours.forEachIndexed { i, hour ->
                val left = i * slot + (slot - width) / 2
                if (hour.reports == 0) return@forEachIndexed
                drawRect(Color.White.copy(alpha = 0.5f), Offset(left, room), Size(width, line))
                if (hour.active > 0) {
                    // At least a visible stub: one short use in an hour is a sign of life.
                    val height = room * (hour.active.toFloat() / hour.reports).coerceIn(0.15f, 1f)
                    drawRect(Color.White, Offset(left, room - height), Size(width, height))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("0", "6", "12", "18", "24").forEach { Text(it, color = Color.White, fontSize = 16.sp) }
        }
    }
}
