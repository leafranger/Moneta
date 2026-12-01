package it.finanze.ezb.dto

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json

/** Busta di ogni risposta di ezBookkeeping: `result` se `success`, altrimenti codice e messaggio d'errore. */
@Serializable
data class Envelope<T>(
    val success: Boolean,
    val result: T? = null,
    val errorCode: Int? = null,
    val errorMessage: String? = null,
)

/**
 * Configurazione JSON unica del modulo.
 * - campi sconosciuti ignorati: il server 2.2.0 restituisce oggetti annidati che non usiamo;
 * - default sempre scritti: il server deve ricevere tutti i campi delle richieste;
 * - null non scritti: un campo assente equivale a "non impostato".
 */
val EzbJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

/** Serializza un enum come il numero intero usato da ezBookkeeping. */
abstract class IntCodeSerializer<E : Enum<E>>(
    private val serialName: String,
    private val values: Array<E>,
    private val code: (E) -> Int,
) : KSerializer<E> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(serialName, PrimitiveKind.INT)

    override fun serialize(encoder: Encoder, value: E) = encoder.encodeInt(code(value))

    override fun deserialize(decoder: Decoder): E {
        val raw = decoder.decodeInt()
        return values.firstOrNull { code(it) == raw }
            ?: throw IllegalArgumentException("Valore $raw non previsto per $serialName")
    }
}
