package uk.co.ekult.ping

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Title(text: String) = Text(text, fontSize = 44.sp, lineHeight = 50.sp, fontWeight = FontWeight.Light)

@Composable
fun Body(text: String, warning: Boolean = false) = Text(
    text,
    color = if (warning) Metro.Amber else Color.Unspecified,
    fontSize = 22.sp,
    lineHeight = 30.sp,
)

@Composable
fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).tap(enabled, onClick = onClick)
            .background(Metro.Cobalt).heightIn(min = 72.dp).padding(16.dp),
        Alignment.Center,
    ) { Text(text, color = Color.White, fontSize = 24.sp, textAlign = TextAlign.Center) }
}

@Composable
fun SmallButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().tap(onClick = onClick)
            .border(2.dp, Color.White).heightIn(min = 60.dp).padding(12.dp),
        Alignment.Center,
    ) { Text(text, fontSize = 20.sp, textAlign = TextAlign.Center) }
}

@Composable
fun TokenField(token: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = token,
        onValueChange = { onChange(it.trim()) },
        label = { Text("Clave") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}
