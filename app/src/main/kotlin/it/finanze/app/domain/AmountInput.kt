package it.finanze.app.domain

/** Stato del tastierino importi: testo digitato (es. `12,5`) con tasti `0`..`9` e `,`. */
data class AmountInput(val text: String = "") {

    private val intero get() = text.substringBefore(',')
    private val decimali get() = text.substringAfter(',', "")

    fun press(key: Char): AmountInput = when {
        key == ',' -> if (',' in text) this else AmountInput(if (text.isEmpty()) "0," else "$text,")
        key !in '0'..'9' -> this
        ',' in text -> if (decimali.length >= MAX_DECIMALI) this else AmountInput(text + key)
        text == "0" -> AmountInput(key.toString())
        intero.length >= MAX_INTERE -> this
        else -> AmountInput(text + key)
    }

    fun backspace(): AmountInput = AmountInput(text.dropLast(1))

    /** Importo in centesimi. */
    val cents: Long
        get() = (intero.ifEmpty { "0" }.toLong() * 100) + decimali.padEnd(MAX_DECIMALI, '0').toLong()

    /** Testo da mostrare, con il punto delle migliaia e la virgola decimale. */
    val display: String
        get() {
            val migliaia = intero.ifEmpty { "0" }.reversed().chunked(3).joinToString(".").reversed()
            return if (',' in text) "$migliaia,$decimali" else migliaia
        }

    val isZero: Boolean get() = cents == 0L

    private companion object {
        const val MAX_INTERE = 7
        const val MAX_DECIMALI = 2
    }
}
