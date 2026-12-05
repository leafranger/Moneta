package it.finanze.app.draft.engine

import android.graphics.Rect
import it.finanze.app.draft.DraftLine
import kotlinx.coroutines.flow.Flow

data class Named(val id: String, val name: String)

/** L'elenco chiuso da cui il motore sceglie: categorie, conti, persone (conti Credito), negozi e tag. */
data class Catalog(
    val categories: List<Named>,
    val accounts: List<Named>,
    val people: List<Named>,
    val places: List<Named>,
    val tags: List<Named>,
    val defaultAccountId: String,
)

/** Una riga letta dalla foto, con la sua posizione se nota. */
data class OcrLine(val text: String, val box: Rect?)

sealed interface EngineEvent {
    data class LineRead(val index: Int, val line: OcrLine) : EngineEvent
    data class Diary(val text: String) : EngineEvent
    data class Progress(val percent: Int) : EngineEvent
    data class LineParsed(val line: DraftLine) : EngineEvent
    data class Done(val output: EngineOutput) : EngineEvent
}

/** Un motore che trasforma foto e frase in un risultato; validazione e conti stanno fuori, in `toDraft` e `planReceipt`. */
interface DraftEngine {
    val name: String
    fun run(photo: ByteArray?, phrase: String, now: Long, catalog: Catalog): Flow<EngineEvent>
}
