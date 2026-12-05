package it.finanze.app.ui.amount

import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.domain.Places
import it.finanze.app.ui.components.TxKind
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/**
 * Legge dal database i dati del modulo all'istante [adesso] (secondi epoch): conti, categorie, tag e gli ultimi 90 giorni
 * di movimenti. [tenuti] sono conti che restano fra le scelte anche se sono persone (quelli della transazione in modifica).
 */
internal suspend fun leggiDati(db: FinanzeDatabase, adesso: Long, zone: ZoneId, tenuti: Set<String> = emptySet()): Dati {
    val dalle = adesso - Places.GIORNI_FINESTRA * 86_400L
    val gruppi = db.tagDao().observeGroups().first()
    return Dati(
        conti = db.accountDao().observeAll().first(),
        categorie = db.categoryDao().observeAll().first(),
        tag = db.tagDao().observeAll().first(),
        gruppi = gruppi,
        gruppoLuogo = Places.groupId(gruppi),
        storico = db.transactionDao().since(dalle).filter { it.time <= adesso },
        predefinito = db.metadataDao().get(MetaKeys.DEFAULT_ACCOUNT),
        ora = Instant.ofEpochSecond(adesso).atZone(zone).hour,
        zone = zone,
        adesso = adesso,
        tenuti = tenuti,
    )
}

/**
 * Elenchi del modulo per il tipo [kind], letti una volta come fa "+ Importo": conti usabili (senza persone), albero e
 * recenti della categoria, negozi, gruppo Luogo e sezioni dei tag. [clock] in secondi epoch.
 */
fun amountChoicesFlow(
    db: FinanzeDatabase,
    kind: TxKind,
    zone: ZoneId = ZoneId.systemDefault(),
    clock: () -> Long = { System.currentTimeMillis() / 1000 },
): Flow<AmountChoices> = flow { emit(leggiDati(db, clock(), zone).choices(kind)) }
