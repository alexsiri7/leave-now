package net.interstellarai.leavenow.devicetest

import android.app.Instrumentation
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** Covers a scenario that [issue] has yet to build. The change that builds it removes this mark. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class ExpectedToFail(val issue: String)

/**
 * Fails a marked test that passes. Only a failed assertion is expected. A crash of the app, a timeout or a step of
 * the setup that breaks is something else. But whatever else keeps [Phone.expect] from finding something is taken for
 * the feature that is missing, so read the reason in the log.
 */
class ExpectedToFailRule : TestRule {
    private val phone = Phone()

    override fun apply(base: Statement, description: Description): Statement {
        val issue = description.getAnnotation(ExpectedToFail::class.java)?.issue ?: return base
        return object : Statement() {
            override fun evaluate() {
                phone.shell("logcat -b crash -c")
                try {
                    base.evaluate()
                } catch (e: AssertionError) {
                    checkAppDidNotCrash()
                    val reason = "Expected to fail until $issue: ${description.methodName}: ${e.message}"
                    print(reason)
                    throw AssumptionViolatedException(reason, e)
                }
                throw AssertionError("${description.methodName} passes now: remove @ExpectedToFail")
            }
        }
    }

    private fun checkAppDidNotCrash() {
        val crashes = phone.shell("logcat -b crash -d")
        check("Process: $APP," !in crashes && ">>> $APP <<<" !in crashes) { "The app crashed:\n$crashes" }
    }

    /** am instrument says nothing about an assumption that failed. */
    private fun print(reason: String) {
        val status = Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\n$reason\n") }
        InstrumentationRegistry.getInstrumentation().sendStatus(0, status)
    }
}
