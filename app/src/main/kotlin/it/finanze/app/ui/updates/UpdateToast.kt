package it.finanze.app.ui.updates

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion
import it.finanze.app.update.SemVer

private val UscitaMorbida = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/** Avviso "Moneta vX disponibile" con "Aggiorna": stesso aspetto e stessa entrata della conferma con "Annulla". */
@Composable
fun UpdateToast(version: SemVer?, onUpdate: () -> Unit, modifier: Modifier = Modifier) {
    val ridotte = LocalReducedMotion.current
    // L'ultima versione resta scritta durante l'uscita
    val ultima = remember { arrayOfNulls<SemVer>(1) }
    if (version != null) ultima[0] = version
    AnimatedVisibility(
        visible = version != null,
        modifier = modifier,
        enter = if (ridotte) {
            fadeIn(tween(MonetaMotion.Fast))
        } else {
            fadeIn(tween(450, easing = UscitaMorbida)) +
                slideInVertically(tween(450, easing = UscitaMorbida)) { it / 3 } +
                scaleIn(tween(450, easing = UscitaMorbida), initialScale = 0.96f)
        },
        exit = if (ridotte) fadeOut(tween(MonetaMotion.Fast)) else fadeOut(tween(250)) + slideOutVertically(tween(250)) { it / 6 },
    ) {
        val v = ultima[0] ?: return@AnimatedVisibility
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Row(
                Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(24.dp).background(MaterialTheme.colorScheme.secondary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondary, modifier = Modifier.size(15.dp))
                }
                Text(
                    "Moneta v$v disponibile",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onUpdate,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inversePrimary),
                ) {
                    Text("Aggiorna", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
