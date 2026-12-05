package it.finanze.app.ui.settings

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.AppContainer
import it.finanze.app.draft.engine.LiteRtRuntime
import it.finanze.app.draft.engine.ModelInfo
import it.finanze.app.draft.engine.ModelStore
import it.finanze.app.prefs.UserPrefs
import java.io.InputStream
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Avviso prima di usare Gemini, da accettare la prima volta. */
const val GEMINI_WARNING =
    "Foto, frase e i nomi di categorie, conti, persone e negozi vanno a Google. " +
        "Con il piano gratuito possono essere usati per migliorare i modelli."

/** Frase della prova di velocità. */
const val SPEED_PHRASE = "Panino 4,50 e acqua 1 euro al Bar Centrale, lo spritz di Nicola 5 euro"

/** "4,2 s · 12,5 token/s"; senza token contati solo il tempo. */
fun speedText(millis: Long, tokens: Int?): String {
    val s = millis / 1000.0
    val tempo = String.format(Locale.ITALIAN, "%.1f s", s)
    return if (tokens == null || millis <= 0) tempo else tempo + String.format(Locale.ITALIAN, " · %.1f token/s", tokens / s)
}

/** Stato del modello: [busy] è il lavoro in corso ("Scarico… 40%"), [message] l'esito dell'ultima operazione. */
data class ModelUi(val installed: ModelInfo? = null, val busy: String? = null, val message: String? = null, val speed: String? = null)

/** Modello sul telefono: scarica (solo su Wi-Fi), importa, elimina e prova la velocità. */
class ModelViewModel(
    private val store: ModelStore,
    private val delete: () -> Unit,
    private val runtime: () -> LiteRtRuntime?,
    private val onWifi: () -> Boolean,
) : ViewModel() {
    private val state = MutableStateFlow(ModelUi(installed = store.installed()))
    val ui: StateFlow<ModelUi> = state.asStateFlow()

    fun download(url: String, sha256: String) {
        if (!onWifi()) {
            state.update { it.copy(message = "Il modello si scarica solo con il Wi-Fi") }
            return
        }
        run("Scarico…") {
            store.download(url.trim(), sha256.trim()) { fatti, totale ->
                if (totale > 0) state.update { it.copy(busy = "Scarico… ${fatti * 100 / totale}%") }
            }
        }
    }

    /** Importa il file scelto; senza SHA-256 scritto lo calcola e lo mostra a fine copia. */
    fun import(input: InputStream, sha256: String) =
        run("Importo…") { input.use { store.import(it, sha256.trim().ifBlank { null }) } }

    fun deleteModel() {
        if (state.value.busy != null) return
        delete()
        state.update { ModelUi(installed = null, message = "Modello eliminato") }
    }

    fun speedTest() {
        if (state.value.busy != null) return
        state.update { it.copy(busy = "Prova in corso…", speed = null) }
        viewModelScope.launch {
            val testo = try {
                withContext(Dispatchers.Default) {
                    val r = runtime() ?: return@withContext "Nessun modello installato"
                    val inizio = System.currentTimeMillis()
                    r.generate(SPEED_PHRASE).collect { }
                    speedText(System.currentTimeMillis() - inizio, r.lastTokenCount)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "Prova non riuscita"
            }
            state.update { it.copy(busy = null, speed = testo) }
        }
    }

    private fun run(label: String, block: suspend () -> Result<ModelInfo>) {
        if (state.value.busy != null) return
        state.update { it.copy(busy = label, message = null) }
        viewModelScope.launch {
            val esito = block()
            state.update {
                ModelUi(
                    installed = store.installed(),
                    message = esito.fold({ "Modello installato · SHA-256 ${it.sha256}" }, { e -> e.message ?: "Operazione non riuscita" }),
                )
            }
        }
    }

    companion object {
        fun factory(container: AppContainer, context: Context): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ModelViewModel(container.models, container::deleteModel, container::currentRuntime, onWifi = { onWifi(context) })
            }
        }

        private fun onWifi(context: Context): Boolean {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
    }
}

/** Pagina Modello AI: motore, modello sul telefono, chiave di Gemini e PC di casa. */
@Composable
fun ModelSettings(settings: SettingsViewModel, model: ModelViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val gemini by settings.gemini.collectAsState()
    val pc by settings.ollama.collectAsState()
    val ui by model.ui.collectAsState()
    val context = LocalContext.current
    var url by rememberSaveable { mutableStateOf("") }
    var sha by rememberSaveable { mutableStateOf("") }
    var chiave by rememberSaveable { mutableStateOf("") }
    val scegliFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { context.contentResolver.openInputStream(it) }?.let { model.import(it, sha) }
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Indietro") }
            Text("Modello AI", style = MaterialTheme.typography.titleMedium)
        }
        Titolo("Motore")
        Scelta("Telefono", gemini.engine == UserPrefs.ENGINE_PHONE) { settings.setEngine(UserPrefs.ENGINE_PHONE) }
        Scelta("Gemini", gemini.engine == UserPrefs.ENGINE_GEMINI) { settings.setEngine(UserPrefs.ENGINE_GEMINI) }
        Scelta("PC di casa", gemini.engine == UserPrefs.ENGINE_OLLAMA) { settings.setEngine(UserPrefs.ENGINE_OLLAMA) }

        Titolo("Modello sul telefono")
        Text(ui.installed?.let { "${it.file.name} · ${formatBytes(it.sizeBytes)}" } ?: "Nessun modello installato")
        ui.busy?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        ui.message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        OutlinedTextField(url, { url = it }, label = { Text("Indirizzo del modello") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(sha, { sha = it }, label = { Text("SHA-256 atteso") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val shaValido = sha.trim().length == 64
        Row {
            TextButton(onClick = { model.download(url, sha) }, enabled = ui.busy == null && url.isNotBlank() && shaValido) { Text("Scarica") }
            TextButton(onClick = { scegliFile.launch(arrayOf("*/*")) }, enabled = ui.busy == null && (sha.isBlank() || shaValido)) { Text("Importa da file") }
            TextButton(onClick = model::deleteModel, enabled = ui.busy == null && ui.installed != null) { Text("Elimina") }
        }
        TextButton(onClick = model::speedTest, enabled = ui.busy == null && ui.installed != null) { Text("Prova la velocità") }
        ui.speed?.let { Text(it) }

        Titolo("Gemini")
        Text(GEMINI_WARNING, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            chiave, { chiave = it },
            label = { Text(if (gemini.hasKey) "Chiave salvata" else "Chiave di Gemini") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        gemini.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row {
            TextButton(onClick = { settings.saveGeminiKey(chiave); chiave = "" }, enabled = chiave.isNotBlank()) { Text("Salva la chiave") }
            TextButton(onClick = { settings.saveGeminiKey("") }, enabled = gemini.hasKey) { Text("Cancella la chiave") }
        }

        PcDiCasa(settings, pc)
        Spacer(Modifier.height(24.dp))
    }
    if (gemini.askWarning) {
        AlertDialog(
            onDismissRequest = settings::dismissGeminiWarning,
            title = { Text("Usare Gemini?") },
            text = { Text(GEMINI_WARNING) },
            confirmButton = { TextButton(onClick = settings::acceptGeminiWarning) { Text("Accetto") } },
            dismissButton = { TextButton(onClick = settings::dismissGeminiWarning) { Text("Annulla") } },
        )
    }
}

/** Indirizzo, modello e header di accesso di Ollama sul PC di casa, con "Prova collegamento". */
@Composable
private fun PcDiCasa(settings: SettingsViewModel, pc: OllamaUi) {
    var indirizzo by rememberSaveable { mutableStateOf(pc.url) }
    var modello by rememberSaveable { mutableStateOf(pc.model) }
    var nomeHeader by rememberSaveable { mutableStateOf(pc.headerName) }
    // remember, non rememberSaveable: il valore è un segreto e non deve finire nello stato salvato
    var valoreHeader by remember { mutableStateOf("") }
    Titolo("PC di casa")
    OutlinedTextField(
        indirizzo, { indirizzo = it },
        label = { Text("Indirizzo") },
        placeholder = { Text("https://dominio/ollama") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(modello, { modello = it }, label = { Text("Modello") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(nomeHeader, { nomeHeader = it }, label = { Text("Header di accesso") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        valoreHeader, { valoreHeader = it },
        label = { Text(if (pc.hasHeader) "Valore salvato" else "Valore dell'header") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
    )
    pc.message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    Row {
        TextButton(onClick = {
            if (settings.saveOllama(indirizzo, modello, nomeHeader, valoreHeader)) valoreHeader = ""
        }) { Text("Salva") }
        TextButton(onClick = {
            if (settings.testOllama(indirizzo, modello, nomeHeader, valoreHeader)) valoreHeader = ""
        }, enabled = !pc.testing) { Text("Prova collegamento") }
    }
    TextButton(onClick = settings::clearOllamaHeader, enabled = pc.hasHeader) { Text("Cancella il valore") }
}

@Composable
private fun Titolo(testo: String) {
    Text(testo, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
}

@Composable
private fun Scelta(testo: String, scelta: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = scelta, onClick = onClick)
        Text(testo)
    }
}
