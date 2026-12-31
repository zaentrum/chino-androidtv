package cloud.nalet.chino.tv.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** What became of a person's word that a title is the wrong one (6.C31), by
 *  chino-api's word for it. */
enum class WrongState(val wire: String) {
    Reported("reported"),
    Corrected("corrected"),
    Checked("checked"),
}

/**
 * `wrong` as chino-api says it on a title or an episode, and in the answer to
 * a press: a state, or null for no word ([Says]); [Unsaid] where the field is
 * left out or holds what this app doesn't know, which says nothing.
 */
@Serializable(with = WrongSaidSerializer::class)
sealed interface WrongSaid {
    data object Unsaid : WrongSaid
    data class Says(val state: WrongState?) : WrongSaid
}

object WrongSaidSerializer : KSerializer<WrongSaid> {
    // Nullable, so that a null is read here ("no word") and not taken for a
    // field left out.
    override val descriptor = JsonElement.serializer().nullable.descriptor

    override fun deserialize(decoder: Decoder): WrongSaid {
        val said = (decoder as JsonDecoder).decodeJsonElement()
        if (said is JsonNull) return WrongSaid.Says(null)
        val word = (said as? JsonPrimitive)?.takeIf { it.isString }?.content
        return WrongState.entries.firstOrNull { it.wire == word }?.let { WrongSaid.Says(it) } ?: WrongSaid.Unsaid
    }

    override fun serialize(encoder: Encoder, value: WrongSaid) {
        val word = (value as? WrongSaid.Says)?.state?.wire
        (encoder as JsonEncoder).encodeJsonElement(JsonPrimitive(word))
    }
}
