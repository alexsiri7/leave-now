package net.interstellarai.leavenow.trip

import org.junit.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** Covers a scenario that [issue] has yet to build. The change that builds it removes this mark. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class ExpectedToFail(val issue: String)

/** Skips a marked test whose assertion fails, and fails one that passes. Any other exception fails it too. */
class ExpectedToFailRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement {
        val issue = description.getAnnotation(ExpectedToFail::class.java)?.issue ?: return base
        return object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } catch (e: AssertionError) {
                    val reason = "Expected to fail until $issue: ${description.methodName}: ${e.message}"
                    println(reason)
                    throw AssumptionViolatedException(reason, e)
                }
                throw AssertionError("${description.methodName} passes now: remove @ExpectedToFail")
            }
        }
    }
}
