package it.finanze.app.ui.draft

import android.Manifest
import android.content.pm.PackageManager
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import it.finanze.app.ui.theme.LocalReducedMotion

/**
 * Foglio con il campo della frase ("Chi ha preso cosa? Facoltativo" se c'è già la foto), il microfono da tenere
 * premuto e "Analizza". La dettatura prova prima il riconoscimento sul telefono; se manca o non sa l'italiano
 * passa a quello di serie, dopo il consenso ("Dettatura online"). Consenso ([onlineAccepted]) e ripiego
 * ([onDeviceFails]) si ricordano fra un foglio e l'altro: [onOnlineAccepted] e [onOnDeviceFailed] li salvano, così la
 * domanda compare una volta sola. Con [highlightVoice] (da "Voce") il microfono è in evidenza.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhraseSheet(
    hasPhoto: Boolean,
    highlightVoice: Boolean,
    onAnalyze: (String) -> Unit,
    onDismiss: () -> Unit,
    onlineAccepted: Boolean = false,
    onDeviceFails: Boolean = false,
    onOnlineAccepted: () -> Unit = {},
    onOnDeviceFailed: () -> Unit = {},
) {
    val context = LocalContext.current
    var saved by rememberSaveable { mutableStateOf("") }
    val hasDictation = remember { SpeechRecognizer.isRecognitionAvailable(context) || onDeviceDictationAvailable(context) }
    val dictation = remember {
        Dictation(
            onDevice = if (onDeviceDictationAvailable(context)) ({ AndroidSpeechEngine(context, onDevice = true) }) else null,
            standard = if (SpeechRecognizer.isRecognitionAvailable(context)) ({ AndroidSpeechEngine(context, onDevice = false) }) else null,
            onlineAccepted = onlineAccepted,
            startWithStandard = onDeviceFails,
            onFellBack = onOnDeviceFailed,
            onOnlineAccepted = onOnlineAccepted,
        ).also { it.setText(saved) }
    }
    DisposableEffect(dictation) { onDispose { dictation.close() } }
    val ui by dictation.ui.collectAsState()
    LaunchedEffect(ui.text) { saved = ui.text }
    var denied by remember { mutableStateOf(false) }

    // Il permesso si chiede alla prima pressione; concesso, serve una pressione nuova
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> denied = !ok }
    fun press() {
        denied = false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            dictation.press()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val hearing = ui.listening || ui.partial.isNotBlank()
            OutlinedTextField(
                value = if (ui.partial.isNotBlank()) "${ui.text} ${ui.partial}".trim() else ui.text,
                onValueChange = dictation::setText,
                readOnly = hearing,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (hasPhoto) "Chi ha preso cosa? Facoltativo" else "Cosa hai speso?") },
                minLines = 2,
            )
            if (hasDictation) {
                HoldToTalk(
                    ui = ui,
                    reducedMotion = LocalReducedMotion.current,
                    onPress = ::press,
                    onLock = dictation::lock,
                    onRelease = dictation::release,
                    onCancel = dictation::cancel,
                    onStop = dictation::stop,
                    highlight = highlightVoice,
                )
            } else {
                Text("Questo telefono non ha la dettatura.", style = MaterialTheme.typography.bodySmall)
            }
            ui.message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (denied) Text("Senza il permesso del microfono non posso ascoltarti.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Button(
                onClick = { onAnalyze(ui.text.trim()) },
                enabled = !hearing && (hasPhoto || ui.text.isNotBlank()),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Analizza") }
        }
    }
    if (ui.askOnline) {
        AlertDialog(
            onDismissRequest = { dictation.answerOnline(false) },
            title = { Text("Dettatura online") },
            text = { Text("Sul telefono non c'è la dettatura offline: la voce passa dal servizio vocale di Google.") },
            confirmButton = { TextButton(onClick = { dictation.answerOnline(true) }) { Text("Detta lo stesso") } },
            dismissButton = { TextButton(onClick = { dictation.answerOnline(false) }) { Text("Scrivi") } },
        )
    }
}
