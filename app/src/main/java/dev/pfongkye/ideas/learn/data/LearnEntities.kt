package dev.pfongkye.ideas.learn.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/**
 * One learner. The id of this row is the `profile_id` that every other Learn table carries (learn.md section 10).
 * [kind] is a `LearnerKind` name and [contentLanguage] a `ContentLanguage` name. [avatar] is a key of `LearnAvatars`.
 * [level] is a school grade written as text for now.
 */
@Entity(tableName = "learner_profile")
data class LearnerProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val avatar: String,
    val kind: String,
    val level: String,
    @ColumnInfo(name = "content_language") val contentLanguage: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * One setting of one profile, as text. Defaults, per-step providers and the privacy value live here, so a new setting
 * needs no schema change. The rows of a profile go with it (cascade).
 */
@Entity(
    tableName = "learn_settings",
    primaryKeys = ["profile_id", "key"],
    foreignKeys = [
        ForeignKey(
            entity = LearnerProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profile_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class LearnSettingEntity(
    @ColumnInfo(name = "profile_id") val profileId: String,
    val key: String,
    val value: String,
)
