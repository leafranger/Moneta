package it.finanze.app.ui.people

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.finanze.app.domain.EzbIconTable
import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.personGlyph
import it.finanze.app.draft.engine.rotationDegrees
import it.finanze.app.images.CUSTOM_ICON_MAX_SIDE
import it.finanze.app.images.iconPng
import it.finanze.app.images.pendingIcon
import it.finanze.app.ui.components.CategoryIcon
import it.finanze.app.ui.components.PersonIcon
import it.finanze.app.ui.images.sampleSizeFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Icona della persona (spec 3b.2 §5.4): le icone dei conti di ezBookkeeping, le icone personalizzate già sul server
 * ([customIcons], solo con la sessione) e "Carica immagine" dal selettore di foto di sistema, che passa a [onImage] il PNG
 * già pronto per il server. Senza sessione l'immagine non si può caricare e lo dice.
 * La scelta attuale: [stagedIcon] (un'immagine appena caricata) se c'è, altrimenti [icon] con [iconType].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonIconPicker(
    icon: String,
    iconType: Int,
    stagedIcon: String?,
    colorArgb: Long,
    customIcons: List<String>,
    sessionValid: Boolean,
    onIcon: (String) -> Unit,
    onCustomIcon: (String) -> Unit,
    onImage: (ByteArray) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var illeggibile by remember { mutableStateOf(false) }
    val scegli = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val png = loadIconPng(context.contentResolver, uri)
            illeggibile = png == null
            if (png != null) onImage(png)
        }
    }
    val tonda = RoundedCornerShape(12.dp)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // L'immagine scelta che non è fra quelle della griglia: appena caricata, in attesa o non ancora scaricata
        val immagine = stagedIcon?.let(::pendingIcon) ?: icon.takeIf { iconType == 1 && (it !in customIcons || !sessionValid) }
        if (immagine != null) {
            Cella(selected = true, descrizione = "Immagine scelta", onClick = {}) {
                PersonIcon(personGlyph(immagine, 1), colorArgb, size = 28.dp)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EzbIconTable.conti.forEach { (id, glifo) ->
                Cella(selected = stagedIcon == null && iconType == 0 && icon == id, descrizione = glifo.name, onClick = { onIcon(id) }) {
                    CategoryIcon(glifo, Color(colorArgb), 26.dp)
                }
            }
        }
        if (sessionValid && customIcons.isNotEmpty()) {
            Text("Le tue icone", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                customIcons.forEach { id ->
                    Cella(selected = stagedIcon == null && iconType == 1 && icon == id, descrizione = "Icona personalizzata", onClick = { onCustomIcon(id) }) {
                        CategoryIcon(EzbIcons.category(id, 1), null, 28.dp)
                    }
                }
            }
        }
        OutlinedButton(
            onClick = {
                illeggibile = false
                scegli.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            enabled = sessionValid,
            shape = tonda,
        ) {
            Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Carica immagine")
        }
        if (!sessionValid) {
            Text("Serve l'accesso con la sessione (Impostazioni)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (illeggibile) {
            Text("Immagine non leggibile: prova con un'altra", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun Cella(selected: Boolean, descrizione: String, onClick: () -> Unit, contenuto: @Composable () -> Unit) {
    val forma = RoundedCornerShape(12.dp)
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(48.dp)
            .clip(forma)
            .background(if (selected) cs.secondaryContainer else cs.surfaceContainer)
            .then(if (selected) Modifier.border(2.dp, cs.secondary, forma) else Modifier)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                contentDescription = descrizione
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) { contenuto() }
}

/**
 * L'immagine scelta come PNG per un'icona personalizzata: dritta (rotazione EXIF), decodificata già ridotta e poi
 * tagliata al quadrato centrale di al massimo [CUSTOM_ICON_MAX_SIDE] px ([iconPng]). Null se non si legge.
 */
internal suspend fun loadIconPng(resolver: ContentResolver, uri: Uri): ByteArray? = withContext(Dispatchers.Default) {
    try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Con inJustDecodeBounds decodeStream restituisce sempre null: le misure arrivano in bounds
        val stream = resolver.openInputStream(uri) ?: return@withContext null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        // Il lato corto resta almeno quello dell'icona: il quadrato centrale non si ingrandisce
        val corto = minOf(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(corto, corto, CUSTOM_ICON_MAX_SIDE) }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return@withContext null
        val rotazione = resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        val dritta = if (rotazione == 0) bitmap else {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(rotazione.toFloat()) }, true)
        }
        iconPng(dritta).also {
            if (dritta !== bitmap) dritta.recycle()
            bitmap.recycle()
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}
