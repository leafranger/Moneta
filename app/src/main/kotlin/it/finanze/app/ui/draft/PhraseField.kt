package it.finanze.app.ui.draft

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.util.Locale

/** Messaggio breve per un errore del riconoscimento. */
private fun dictationError(code: Int): String = when (code) {
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Non ho sentito nulla. Riprova."
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Senza rete la dettatura non funziona."
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Serve il permesso del microfono."
    else -> "La dettatura non è riuscita."
}

/** Vero se il telefono sa dettare senza rete: altrimenti la dettatura passa dai server del servizio vocale. */
private fun offlineDictation(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

/**
 * Foglio con il campo della frase ("Chi ha preso cosa? Facoltativo" se c'è già la foto), il microfono e "Analizza".
 * Con [startVoice] la dettatura parte subito. La dettatura prova prima il riconoscimento sul telefono
 * (`EXTRA_PREFER_OFFLINE`); se non c'è, chiede conferma prima di usare quello online.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhraseSheet(hasPhoto: Boolean, startVoice: Boolean, onAnalyze: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var warn by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val onDevice = remember { offlineDictation(context) }
    // Sul telefono se c'è (API 33+); altrimenti quello di serie, dopo l'avviso
    val recognizer = remember {
        when {
            onDevice -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> null
        }
    }
    DisposableEffect(recognizer) { onDispose { recognizer?.destroy() } }

    fun listen() {
        val r = recognizer ?: return
        r.setRecognitionListener(object : RecognitionListener {
            private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            override fun onResults(results: Bundle?) {
                best(results)?.let { text = if (text.isBlank()) it else "$text $it" }
                partial = ""
                listening = false
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partial = best(partialResults).orEmpty()
            }
            override fun onError(error: Int) {
                partial = ""
                listening = false
                // Nessuna parola riconosciuta o silenzio: non è un guasto, basta riprovare
                message = dictationError(error)
            }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.ITALIAN.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            },
        )
        message = null
        listening = true
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) denied = true else if (offlineDictation(context)) listen() else warn = true
    }
    fun toggle() {
        denied = false
        if (listening) {
            recognizer?.stopListening()
            listening = false
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        } else if (offlineDictation(context)) listen() else warn = true
    }
    LaunchedEffect(Unit) { if (startVoice && recognizer != null) toggle() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = if (listening && partial.isNotBlank()) "$text $partial".trim() else text,
                    onValueChange = { text = it },
                    readOnly = listening,
                    modifier = Modifier.weight(1f),
                    label = { Text(if (hasPhoto) "Chi ha preso cosa? Facoltativo" else "Cosa hai speso?") },
                    minLines = 2,
                )
                if (recognizer != null) {
                    IconButton(onClick = ::toggle) {
                        Icon(if (listening) Icons.Rounded.Stop else Icons.Rounded.Mic, contentDescription = if (listening) "Ferma" else "Detta")
                    }
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (denied) Text("Senza il permesso del microfono non posso ascoltarti.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (recognizer == null) Text("Questo telefono non ha la dettatura.", style = MaterialTheme.typography.bodySmall)
            Button(
                onClick = { onAnalyze(text.trim()) },
                enabled = hasPhoto || text.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Analizza") }
        }
    }
    if (warn) {
        AlertDialog(
            onDismissRequest = { warn = false },
            title = { Text("Dettatura online") },
            text = { Text("Sul telefono non c'è la dettatura offline: la voce passa dal servizio vocale di Google.") },
            confirmButton = { TextButton(onClick = { warn = false; listen() }) { Text("Detta lo stesso") } },
            dismissButton = { TextButton(onClick = { warn = false }) { Text("Scrivi") } },
        )
    }
}
