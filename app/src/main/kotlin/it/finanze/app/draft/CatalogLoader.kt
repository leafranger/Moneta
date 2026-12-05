package it.finanze.app.draft

import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.domain.Places
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.Named
import kotlinx.coroutines.flow.first

/** Conto di tipo Credito: così ezBookkeeping rappresenta una persona. */
private const val CREDIT_CATEGORY = 6

/** L'elenco chiuso da cui sceglie il motore, letto dal database della sessione. Nascosti esclusi. */
suspend fun loadCatalog(db: FinanzeDatabase): Catalog {
    val accounts = db.accountDao().observeAll().first().filterNot { it.hidden }
    val categories = db.categoryDao().observeAll().first().filterNot { it.hidden || it.parentId == "0" }
    val tags = db.tagDao().observeAll().first().filterNot { it.hidden }
    val place = Places.groupId(db.tagDao().observeGroups().first())
    val preferred = db.metadataDao().get(MetaKeys.DEFAULT_ACCOUNT)
    val money = accounts.filter { it.category != CREDIT_CATEGORY }
    return Catalog(
        categories = categories.map { Named(it.id, it.name) },
        accounts = money.map { Named(it.id, it.name) },
        people = accounts.filter { it.category == CREDIT_CATEGORY }.map { Named(it.id, it.name) },
        places = tags.filter { it.groupId == place }.map { Named(it.id, it.name) },
        tags = tags.filter { it.groupId != place }.map { Named(it.id, it.name) },
        defaultAccountId = money.firstOrNull { it.id == preferred }?.id ?: money.firstOrNull()?.id.orEmpty(),
    )
}
