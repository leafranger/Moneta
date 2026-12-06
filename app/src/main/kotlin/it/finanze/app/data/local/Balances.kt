package it.finanze.app.data.local

import androidx.room.withTransaction
import it.finanze.app.domain.pendingDeltas
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge

/**
 * I conti con il saldo mostrato (spec 3b.2 §6.1): il saldo del server più l'effetto dei movimenti non ancora
 * confermati ([pendingDeltas]). Un solo calcolo per tutte le schermate.
 *
 * Conti e movimenti si rileggono insieme, in una transazione, a ogni cambiamento di una delle due tabelle: quando
 * l'invio conferma un movimento il suo effetto passa nello stesso momento dal calcolo al saldo salvato, e due letture
 * separate potrebbero contarlo due volte (o nessuna) per un istante.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun observeAccountsWithPending(db: FinanzeDatabase): Flow<List<AccountEntity>> =
    merge(db.accountDao().observeAll(), db.transactionDao().observeUnconfirmed())
        .conflate()
        .mapLatest {
            db.withTransaction { withPending(db.accountDao().all(), db.transactionDao().unconfirmed()) }
        }
        .distinctUntilChanged()

private fun withPending(accounts: List<AccountEntity>, unconfirmed: List<TransactionEntity>): List<AccountEntity> {
    val deltas = pendingDeltas(unconfirmed)
    return accounts.map { a -> deltas[a.id]?.let { a.copy(balanceCents = a.balanceCents + it) } ?: a }
}
