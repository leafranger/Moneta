package it.finanze.ezb.dto

import kotlinx.serialization.Serializable

/** Tipo di template: NORMAL = spesa rapida, SCHEDULE = ricorrenza gestita dal server. */
@Serializable(with = TemplateTypeSerializer::class)
enum class TemplateType(val code: Int) { NORMAL(1), SCHEDULE(2) }

object TemplateTypeSerializer :
    IntCodeSerializer<TemplateType>("TemplateType", TemplateType.entries.toTypedArray(), { it.code })

/**
 * Template (`TransactionTemplateInfoResponse`, v2.2.0): i campi della transazione sono inline,
 * seguiti da quelli del template. scheduledFrequencyType: 0 off, 1 settimanale, 2 mensile,
 * 3 giornaliera, 4 annuale, 5 ogni N giorni. scheduledStatus: 1 attiva, 2 disattivata, 3 scaduta.
 */
@Serializable
data class TemplateDto(
    val id: String,
    val type: TxType,
    val categoryId: String = "0",
    val sourceAccountId: String = "0",
    val destinationAccountId: String? = null,
    val sourceAmount: Long = 0,
    val destinationAmount: Long? = null,
    val tagIds: List<String> = emptyList(),
    val comment: String = "",
    val templateType: TemplateType,
    val name: String,
    val scheduledFrequencyType: Int? = null,
    val scheduledFrequency: String? = null,
    val scheduledStartDate: String? = null,
    val scheduledEndDate: String? = null,
    val scheduledAt: Int? = null,
    val scheduledStatus: Int? = null,
    val nextScheduledTime: Long? = null,
    val timeZone: String? = null,
    val displayOrder: Int = 0,
    val hidden: Boolean = false,
)
