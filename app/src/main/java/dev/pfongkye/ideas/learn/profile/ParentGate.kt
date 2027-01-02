package dev.pfongkye.ideas.learn.profile

/** What a parent PIN (or the phone's biometric prompt) protects (R24.1, learn.md section 3). */
enum class ParentAction {
    /** Opening a profile marked adult from the picker. */
    OPEN_ADULT_PROFILE,

    /** Changing any setting of a child profile. */
    CHANGE_CHILD_SETTINGS,

    /** Deleting a profile. */
    DELETE_PROFILE,

    /** Choosing "Allow cloud" for a child profile (R27.3). */
    ALLOW_CLOUD_FOR_CHILD,

    /** Accepting generated cards on a child profile (R39.3). */
    ACCEPT_GENERATED_CARDS,
}

/**
 * The hook of the parent PIN. Every place that needs it calls [allow] and does nothing when it returns false.
 *
 * STEP 7 (not built): the PIN is stored hashed with a salt, five wrong PINs lock the prompt for 5 minutes (R24). Until
 * then [AlwaysAllowParentGate] is wired in `LearnComponents` and every action is allowed, so none of these actions is
 * protected yet.
 */
interface ParentGate {
    /** True when [action] on [profile] may go ahead. May show a prompt. */
    suspend fun allow(action: ParentAction, profile: LearnerProfile): Boolean
}

/** The gate of step 1: allows everything. Replaced in step 7. */
object AlwaysAllowParentGate : ParentGate {
    override suspend fun allow(action: ParentAction, profile: LearnerProfile): Boolean = true
}
