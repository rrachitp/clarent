package dev.rrachitp.mtl.core.testing

import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Runs [apply] (e.g. Robolectric's `RuntimeEnvironment.setQualifiers`) before the inner rules, so the compose
 * rule's activity starts with the right window size. Use with a lower `order` than the compose rule.
 */
class BeforeRule(
    private val apply: () -> Unit,
) : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement = object : Statement() {
        override fun evaluate() {
            apply()
            base.evaluate()
        }
    }
}
