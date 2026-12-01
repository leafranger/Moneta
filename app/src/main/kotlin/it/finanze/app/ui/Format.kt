package it.finanze.app.ui

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ITALIANO = Locale.ITALIAN
private val NUMERI = DecimalFormatSymbols(Locale.ITALY)
private val DATA = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", ITALIANO)
private val ROMA: ZoneId = ZoneId.of("Europe/Rome")

/** Importo in centesimi come lo legge una persona in Italia: `€ 1.234,56`, `-€ 0,05`. */
fun formatCents(cents: Long, currency: String = "EUR"): String {
    val simbolo = if (currency == "EUR") "€" else currency
    val numero = DecimalFormat("#,##0.00", NUMERI).format(Math.abs(cents) / 100.0)
    return (if (cents < 0) "-" else "") + "$simbolo $numero"
}

/** Data e ora di una transazione, nel fuso in cui è stata registrata. */
fun formatTime(unix: Long, utcOffsetMinutes: Int): String =
    DATA.format(Instant.ofEpochSecond(unix).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetMinutes * 60)))

/** Data e ora di un evento dell'app (es. ultima sync), nel fuso di Roma. */
fun formatLocal(unix: Long): String = DATA.format(Instant.ofEpochSecond(unix).atZone(ROMA))
