package dev.pfongkye.ideas.profile

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class FieldKind {
    @SerialName("text") TEXT,
    @SerialName("name") NAME,
    @SerialName("date") DATE,
    @SerialName("phone") PHONE,
    @SerialName("email") EMAIL,
    @SerialName("postal_code") POSTAL_CODE,
    @SerialName("social_security") SOCIAL_SECURITY,
}

enum class FieldSection(val labelFr: String) {
    IDENTITY("Identité"),
    CONTACT("Contact"),
    SCHOOL("École"),
    HEALTH("Santé"),
    ADMIN("Administratif"),
}

/** One entry of `assets/profile/standard-fields.json`. */
@Serializable
data class StandardField(
    val key: String,
    val labelFr: String,
    val labelEn: String,
    val section: String,
    val kind: FieldKind = FieldKind.TEXT,
    /** Labels found on forms, lower case, used by the deterministic matcher. */
    val synonyms: List<String> = emptyList(),
    val formatHint: String = "",
) {
    val fieldSection: FieldSection get() = FieldSection.entries.firstOrNull { it.labelFr == section } ?: FieldSection.ADMIN
}

@Serializable
private data class Catalogue(val version: Int = 1, val fields: List<StandardField> = emptyList())

/** The catalogue of standard fields. */
class StandardFields(val fields: List<StandardField>) {
    private val byKey = fields.associateBy { it.key }

    operator fun get(key: String): StandardField? = byKey[key]

    fun inSection(section: FieldSection): List<StandardField> = fields.filter { it.fieldSection == section }

    companion object {
        const val ASSET = "profile/standard-fields.json"
        private val JSON = Json { ignoreUnknownKeys = true }

        fun parse(text: String): StandardFields = StandardFields(JSON.decodeFromString(Catalogue.serializer(), text).fields)

        fun load(context: android.content.Context): StandardFields =
            parse(context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() })
    }
}
