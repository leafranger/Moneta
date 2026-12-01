package it.finanze.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.MonetaTheme

/** Avviso arancio scuro con un'azione a destra (es. "3 transazioni non sincronizzate · Riprova"). */
@Composable
fun WarningBanner(text: String, action: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(MonetaColors.AlertBg, RoundedCornerShape(14.dp))
            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = MonetaColors.AlertText, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MonetaColors.AlertText, modifier = Modifier.weight(1f))
        TextButton(onClick = onAction, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
            Text(action, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Preview
@Composable
private fun WarningBannerPreview() {
    MonetaTheme {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            WarningBanner("3 transazioni non ancora inviate", "Riprova", {})
        }
    }
}
