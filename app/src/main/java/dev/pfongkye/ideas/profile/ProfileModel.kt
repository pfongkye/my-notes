package dev.pfongkye.ideas.profile

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Who a [Person] of the profile is. Only used to group and to pick whose details fill a form. */
@Serializable
enum class PersonType {
    @SerialName("me") ME,
    @SerialName("partner") PARTNER,
    @SerialName("child") CHILD,
    @SerialName("other") OTHER,
}

/** A field the user named themselves, outside the standard catalogue. */
@Serializable
data class CustomField(val label: String, val value: String)

/**
 * One person with typed details. [fields] maps a standard field key (see [StandardFields]) to its value as stored:
 * dates are ISO (YYYY-MM-DD), phones are digits only, the rest is the text typed. Values are personal data and
 * are never logged.
 */
@Serializable
data class Person(
    val id: String,
    val type: PersonType = PersonType.OTHER,
    val displayName: String = "",
    val fields: Map<String, String> = emptyMap(),
    val custom: List<CustomField> = emptyList(),
) {
    // Keep values out of any accidental log line.
    override fun toString(): String = "Person(id=$id, type=$type, fields=${fields.size}, custom=${custom.size})"
}

@Serializable
data class Profile(val people: List<Person> = emptyList()) {
    override fun toString(): String = "Profile(people=${people.size})"

    fun person(id: String): Person? = people.firstOrNull { it.id == id }

    fun upsert(person: Person): Profile =
        if (people.any { it.id == person.id }) copy(people = people.map { if (it.id == person.id) person else it })
        else copy(people = people + person)

    fun remove(id: String): Profile = copy(people = people.filterNot { it.id == id })

    companion object {
        val EMPTY = Profile()
    }
}
