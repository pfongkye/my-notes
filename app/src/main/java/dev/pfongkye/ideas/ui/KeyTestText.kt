package dev.pfongkye.ideas.ui

import android.content.Context
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.KeyTestResult

/** The plain-language line for a key check. It never includes the key. */
fun KeyTestResult.text(context: Context): String = when (this) {
    KeyTestResult.Valid -> context.getString(R.string.key_test_valid)
    KeyTestResult.NoKey -> context.getString(R.string.key_test_none)
    KeyTestResult.Blocked -> context.getString(R.string.key_test_blocked)
    is KeyTestResult.Rejected -> context.getString(R.string.key_test_rejected)
    KeyTestResult.Offline -> context.getString(R.string.key_test_offline)
    is KeyTestResult.ProviderProblem -> context.getString(R.string.key_test_problem, code)
    KeyTestResult.Failed -> context.getString(R.string.key_test_failed)
}
