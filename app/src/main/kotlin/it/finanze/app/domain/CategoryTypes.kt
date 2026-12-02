package it.finanze.app.domain

/**
 * Tipo di categoria sul server per un tipo di movimento: 1 entrata, 2 uscita, 3 trasferimento;
 * i movimenti usano 2 entrata, 3 uscita, 4 trasferimento. Mai confrontarli direttamente.
 */
fun categoryTypeFor(txType: Int): Int = when (txType) {
    2 -> 1
    3 -> 2
    4 -> 3
    else -> throw IllegalArgumentException("Tipo di movimento sconosciuto: $txType")
}
