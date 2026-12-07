package it.finanze.app.ui.draft

import it.finanze.app.domain.AmountInput
import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftField
import it.finanze.app.ui.amount.AmountChoices
import it.finanze.app.ui.amount.AmountUi
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.form.FormActions
import it.finanze.app.ui.form.FormRow
import java.time.Instant
import java.time.ZoneId

/** Righe del modulo nella modifica della bozza: al posto di "Cosa" ci sono le righe dello scontrino. */
val DRAFT_ROWS: Set<FormRow> = setOf(FormRow.CATEGORY, FormRow.PLACE, FormRow.ACCOUNT, FormRow.WHEN, FormRow.TAGS)

/** Limite del server per transazione, negozio compreso. */
private const val MAX_TAG = 10

/** Tag che la spesa avrà alla conferma: quelli scelti più il negozio, se c'è. */
private fun Draft.numeroTag(): Int = tagIds.size + if (place != null) 1 else 0

/**
 * La bozza come stato del modulo. [Draft.time] è in millisecondi, [AmountUi.time] in secondi. Categoria e conto si
 * mostrano solo se sono fra le scelte; i campi che il modulo della bozza non usa restano neutri. "Ieri" è acceso se l'ora
 * della bozza cade il giorno prima di [now], nel fuso [zone].
 */
fun draftFormUi(
    draft: Draft,
    choices: AmountChoices,
    now: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
): AmountUi {
    val nodo = choices.tree.firstNotNullOfOrNull { p -> p.children.firstOrNull { it.id == draft.categoryId }?.let { it to p.name } }
    val conto = choices.accounts.firstOrNull { it.id == draft.accountId }
    return AmountUi(
        kind = TxKind.EXPENSE,
        input = AmountInput(),
        places = emptyList(),
        selectedPlaceId = draft.placeTagId,
        placeName = draft.place,
        placeUses = draft.placeTagId?.let { choices.placeUses[it] } ?: 0,
        item = "",
        itemSuggestions = emptyList(),
        note = "",
        categoryId = nodo?.first?.id,
        categoryName = nodo?.first?.name,
        category = nodo?.first,
        categoryParentName = nodo?.second,
        accountId = conto?.id,
        accountName = conto?.name,
        destinationAccountId = null,
        time = draft.time?.div(1000),
        yesterday = draft.time?.let { cadeIeri(it, now(), zone) } ?: false,
        canSave = true,
        missingData = false,
        editing = true,
        selectedTags = draft.tagIds.toSet(),
        hideAmount = false,
        destinationInput = null,
        utcOffset = null,
        dirty = false,
        tagLimitReached = draft.numeroTag() >= MAX_TAG,
    )
}

/** Vero se [ms] cade nel giorno prima di [nowMs], nel fuso [zone]: accende "Ieri". */
private fun cadeIeri(ms: Long, nowMs: Long, zone: ZoneId): Boolean =
    Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() == Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().minusDays(1)

/** Categoria scelta nel selettore. */
fun Draft.withCategory(id: String): Draft = copy(categoryId = id, uncertain = uncertain - DraftField.CATEGORY)

/** Negozio scelto fra quelli esistenti; toccare quello già scelto lo toglie. */
fun Draft.withPlace(tagId: String, name: String): Draft =
    if (placeTagId == tagId) {
        copy(place = null, placeTagId = null, uncertain = uncertain - DraftField.PLACE)
    } else {
        copy(place = name, placeTagId = tagId, uncertain = uncertain - DraftField.PLACE)
    }

/** Negozio nuovo scritto nella ricerca: senza tag, lo crea la conferma (come uno nuovo proposto dal motore). */
fun Draft.withNewPlace(name: String): Draft = copy(place = name.trim(), placeTagId = null, uncertain = uncertain - DraftField.PLACE)

/** Data e ora in millisecondi; null = adesso. */
private fun Draft.withTime(ms: Long?): Draft = copy(time = ms, uncertain = uncertain - DraftField.TIME)

/** Aggiunge o toglie un tag; oltre i 10 (negozio compreso) non entra. */
private fun Draft.withTagToggled(id: String): Draft = when {
    id in tagIds -> copy(tagIds = tagIds - id)
    numeroTag() >= MAX_TAG -> this
    else -> copy(tagIds = tagIds + id)
}

/**
 * Le azioni del modulo che trasformano la bozza con [edit] (DraftViewModel.edit). "Ieri" è il giorno prima alla stessa
 * ora, nel fuso [zone] del telefono; [now] in millisecondi. Le righe che la bozza non ha non fanno nulla.
 */
fun draftFormActions(
    edit: ((Draft) -> Draft) -> Unit,
    onOpenCategory: () -> Unit,
    onOpenPlace: () -> Unit,
    now: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
): FormActions = FormActions(
    onItem = {},
    onOpenCategory = onOpenCategory,
    onOpenPlace = onOpenPlace,
    onOpenDebt = null,
    onAccount = { id -> edit { it.copy(accountId = id, uncertain = it.uncertain - DraftField.ACCOUNT) } },
    onDestination = {},
    onDestinationKey = {},
    onDestinationBackspace = {},
    onTime = { s -> edit { it.withTime(s?.times(1000)) } },
    onYesterday = { edit { it.withTime(Instant.ofEpochMilli(now()).atZone(zone).minusDays(1).toInstant().toEpochMilli()) } },
    onUtcOffset = {},
    onToggleTag = { id -> edit { it.withTagToggled(id) } },
    onNote = {},
    onHideAmount = {},
)
