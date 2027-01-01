package dev.pfongkye.ideas.learn.settings

import dev.pfongkye.ideas.learn.profile.LearnerKind

/** The on-device setting of the Learn module (R26.1). */
enum class ModulePrivacy {
    /** Use the global "Privacy: on-device only" switch. */
    FOLLOW,

    /** No Learn step reaches a cloud provider, whatever the global switch says. */
    ON_DEVICE_ONLY,

    /** Learn steps may reach a cloud provider even when the global switch is on, once the user confirmed. */
    ALLOW_CLOUD,
    ;

    companion object {
        fun fromName(name: String?): ModulePrivacy? = entries.firstOrNull { it.name == name }

        /** Adult profiles follow the app setting. Child profiles stay on the device (R26.1). */
        fun defaultFor(kind: LearnerKind): ModulePrivacy = if (kind == LearnerKind.CHILD) ON_DEVICE_ONLY else FOLLOW
    }
}

/** Why a cloud call was refused. */
enum class CloudBlockReason {
    /** The value is Follow and the global switch is on. */
    GLOBAL_SWITCH,

    /** The value is On-device only. */
    MODULE_ON_DEVICE_ONLY,

    /** The value is Allow cloud, the global switch is on and the confirmation dialog was not accepted. */
    NEEDS_CONFIRMATION,
}

sealed interface CloudAllowed {
    data object Yes : CloudAllowed

    data class No(val reason: CloudBlockReason) : CloudAllowed

    val allowed: Boolean get() = this is Yes
}

/**
 * The precedence rule of R26.2 as a pure function. The module value wins over the global switch in both directions.
 * It applies to Learn calls only: Notes, Forms and Expenses keep reading the global switch through `CloudGateway` and
 * never see this value.
 */
object LearnPrivacy {
    /**
     * @param moduleValue the value stored for the profile
     * @param globalOnDeviceOnly the global "Privacy: on-device only" switch
     * @param cloudConfirmed whether the user accepted the "Allow cloud" dialog (it appears when the global switch is on)
     */
    fun resolve(moduleValue: ModulePrivacy, globalOnDeviceOnly: Boolean, cloudConfirmed: Boolean = false): CloudAllowed =
        when (moduleValue) {
            ModulePrivacy.FOLLOW -> if (globalOnDeviceOnly) CloudAllowed.No(CloudBlockReason.GLOBAL_SWITCH) else CloudAllowed.Yes
            ModulePrivacy.ON_DEVICE_ONLY -> CloudAllowed.No(CloudBlockReason.MODULE_ON_DEVICE_ONLY)
            ModulePrivacy.ALLOW_CLOUD ->
                if (!globalOnDeviceOnly || cloudConfirmed) CloudAllowed.Yes else CloudAllowed.No(CloudBlockReason.NEEDS_CONFIRMATION)
        }
}
