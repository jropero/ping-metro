package uk.co.ekult.ping

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Windows Phone colours: flat, on black. */
object Metro {
    val Cobalt = Color(0xFF0050EF)
    val Red = Color(0xFFE51400)
    val Amber = Color(0xFFF0A30A)
    val Steel = Color(0xFF647687)
    val Muted = Color(0xFFA0A0A0)
    val Bar = Color(0xFF1F1F1F)
}

val GUTTER = 20.dp
private val SQUARE = RoundedCornerShape(0.dp)

/** Microsoft's open stand-in for Segoe UI. */
private val Selawik = FontFamily(
    Font(R.font.selawik_light, FontWeight.Light),
    Font(R.font.selawik_regular, FontWeight.Normal),
    Font(R.font.selawik_semibold, FontWeight.SemiBold),
)

@Composable
fun MetroTheme(content: @Composable () -> Unit) {
    val text = TextStyle(fontFamily = Selawik)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Metro.Cobalt, onPrimary = Color.White,
            background = Color.Black, onBackground = Color.White,
            surface = Color.Black, onSurface = Color.White, onSurfaceVariant = Metro.Muted,
            outline = Metro.Muted, error = Metro.Amber,
        ),
        shapes = Shapes(SQUARE, SQUARE, SQUARE, SQUARE, SQUARE),
        typography = Typography(
            bodyLarge = text.copy(fontSize = 20.sp),
            bodySmall = text.copy(fontSize = 16.sp),
            labelLarge = text.copy(fontSize = 20.sp),
        ),
    ) {
        CompositionLocalProvider(LocalTextStyle provides text, content = content)
    }
}

/** A tap without ripple: the pressed element leans towards the finger. */
@Composable
fun Modifier.tap(
    enabled: Boolean = true,
    label: String? = null,
    role: SemanticsRole = SemanticsRole.Button,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    var pressed by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(source) {
        source.interactions.collect {
            when (it) {
                is PressInteraction.Press -> { at = it.pressPosition; pressed = true }
                is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
            }
        }
    }
    val lean by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "tilt")
    return graphicsLayer {
        if (lean > 0f && size.width > 0 && size.height > 0) {
            rotationY = (at.x / size.width - 0.5f).coerceIn(-0.5f, 0.5f) * 14f * lean
            rotationX = -(at.y / size.height - 0.5f).coerceIn(-0.5f, 0.5f) * 14f * lean
            scaleX = 1f - 0.03f * lean
            scaleY = scaleX
            cameraDistance = 14f * density
        }
    }.clickable(source, indication = null, enabled = enabled, onClickLabel = label, role = role, onClick = onClick)
}

/** A flat block: small label, large light value, details below. */
@Composable
fun Tile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    color: Color = Metro.Cobalt,
    ink: Color = Color.White,
    large: Boolean = false,
    detail: String? = null,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    Column(modifier.background(color).padding(16.dp)) {
        Text(label, color = ink, fontSize = 18.sp, lineHeight = 22.sp)
        Text(
            value,
            Modifier.padding(vertical = 6.dp),
            color = ink,
            fontSize = if (large) 56.sp else 36.sp,
            lineHeight = if (large) 60.sp else 40.sp,
            fontWeight = FontWeight.Light,
        )
        detail?.let { Text(it, color = ink, fontSize = 18.sp, lineHeight = 24.sp) }
        extra()
    }
}

/** Dots running across the top while something loads. Always takes its height, so nothing jumps. */
@Composable
fun LoadingDots(running: Boolean) {
    if (!running) {
        Spacer(Modifier.height(4.dp))
        return
    }
    val time by rememberInfiniteTransition(label = "dots")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "dots")
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        repeat(5) { i ->
            val t = (time - i * 0.05f) / 0.75f
            if (t in 0f..1f) {
                // Fast, slow in the middle, fast again.
                val c = t - 0.5f
                drawCircle(Color.White, 2.dp.toPx(), Offset(size.width * (0.5f + 4 * c * c * c), size.height / 2))
            }
        }
    }
}

@Composable
fun MetroSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, role = SemanticsRole.Switch, onValueChange = onChange)
            .heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, color = Metro.Muted, fontSize = 18.sp)
            Text(if (checked) "activado" else "desactivado", fontSize = 28.sp, fontWeight = FontWeight.Light)
        }
        val shift by animateFloatAsState(if (checked) 1f else 0f, tween(150), label = "switch")
        Canvas(Modifier.size(76.dp, 40.dp)) {
            val line = 2.dp.toPx()
            val inset = 4.dp.toPx()
            val thumb = 16.dp.toPx()
            val track = Size(size.width - line, size.height - 2 * inset - line)
            if (checked) drawRect(Metro.Cobalt, Offset(line / 2, inset + line / 2), track)
            drawRect(Color.White, Offset(line / 2, inset + line / 2), track, style = Stroke(line))
            drawRect(Color.White, Offset((size.width - thumb) * shift, 0f), Size(thumb, size.height))
        }
    }
}

class BarAction(
    @param:DrawableRes val icon: Int,
    val text: String,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/** The bottom bar's round buttons; "más" opens the menu (see [BarMenu]). */
@Composable
fun AppBar(actions: List<BarAction>, onMore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Metro.Bar).padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        actions.forEach { BarButton(it) }
        BarButton(BarAction(R.drawable.ic_more, "más", onClick = onMore))
    }
}

@Composable
private fun BarButton(action: BarAction) {
    Column(
        Modifier.width(108.dp).alpha(if (action.enabled) 1f else 0.4f)
            .tap(enabled = action.enabled, onClick = action.onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(48.dp).border(2.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(action.icon), contentDescription = null, tint = Color.White)
        }
        Text(action.text, fontSize = 16.sp, textAlign = TextAlign.Center)
    }
}

/** Grows out of the top of the bar. */
@Composable
fun BarMenu(open: Boolean, modifier: Modifier = Modifier, items: List<Pair<String, () -> Unit>>) {
    AnimatedVisibility(open, modifier, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(150))) {
        Column(Modifier.fillMaxWidth().background(Metro.Bar).padding(horizontal = GUTTER, vertical = 8.dp)) {
            items.forEach { (text, onClick) ->
                Box(Modifier.fillMaxWidth().tap(onClick = onClick).heightIn(min = 56.dp), Alignment.CenterStart) {
                    Text(text, fontSize = 26.sp, fontWeight = FontWeight.Light)
                }
            }
        }
    }
}
