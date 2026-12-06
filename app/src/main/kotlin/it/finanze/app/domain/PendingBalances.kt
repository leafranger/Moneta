package it.finanze.app.domain

import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.local.serverVersion
import it.finanze.ezb.dto.TxType

// Saldo mostrato = saldo del server + effetto dei movimenti non ancora confermati (spec 3b.2 §6.1).
// Gli importi sono quelli del server, in centesimi: per un conto Credito (una persona) positivo = la persona deve.

/**
 * Effetto di una transazione sui saldi dei conti, per conto: correzione di saldo ed entrata aggiungono all'origine,
 * la spesa toglie dall'origine, il trasferimento toglie dall'origine e aggiunge alla destinazione l'importo di arrivo
 * (uguale a quello di partenza se manca).
 */
fun txEffect(type: Int, source: String, destination: String?, sourceAmount: Long, destinationAmount: Long?): Map<String, Long> {
    val out = mutableMapOf<String, Long>()
    when (type) {
        TxType.MODIFY_BALANCE.code, TxType.INCOME.code -> out.add(source, sourceAmount)
        TxType.EXPENSE.code -> out.add(source, -sourceAmount)
        TxType.TRANSFER.code -> {
            out.add(source, -sourceAmount)
            if (destination != null) out.add(destination, destinationAmount ?: sourceAmount)
        }
    }
    return out
}

/**
 * Quanto cambiano i saldi del server con i movimenti non ancora confermati, per conto (solo i conti che cambiano):
 * una creazione aggiunge il suo effetto, una modifica toglie quello della versione del server e aggiunge il nuovo,
 * un'eliminazione toglie quello della versione del server. Senza la versione del server il vecchio effetto vale 0.
 */
fun pendingDeltas(unconfirmed: List<TransactionEntity>): Map<String, Long> {
    val out = mutableMapOf<String, Long>()
    for (tx in unconfirmed) {
        val delta = when {
            tx.remoteId == null -> effect(tx)
            tx.localChange == LocalChange.MODIFY -> effect(tx).subtract(serverEffect(tx))
            tx.localChange == LocalChange.DELETE -> emptyMap<String, Long>().subtract(serverEffect(tx))
            else -> emptyMap()
        }
        for ((id, cents) in delta) out.add(id, cents)
    }
    return out.filterValues { it != 0L }
}

private fun effect(tx: TransactionEntity) =
    txEffect(tx.type, tx.sourceAccountId, tx.destinationAccountId, tx.sourceAmount, tx.destinationAmount)

private fun serverEffect(tx: TransactionEntity): Map<String, Long> {
    val server = tx.serverVersion() ?: return emptyMap()
    return txEffect(server.type.code, server.sourceAccountId, server.destinationAccountId, server.sourceAmount, server.destinationAmount)
}

private fun MutableMap<String, Long>.add(id: String, cents: Long) {
    this[id] = (this[id] ?: 0L) + cents
}

private fun Map<String, Long>.subtract(other: Map<String, Long>): Map<String, Long> {
    val out = toMutableMap()
    for ((id, cents) in other) out.add(id, -cents)
    return out
}
