import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestOutputEvent
import org.gradle.api.tasks.testing.TestOutputListener
import org.gradle.api.tasks.testing.TestResult

plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.4.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.10" apply false
    id("com.android.test") version "8.13.2" apply false
    id("androidx.baselineprofile") version "1.4.1" apply false
    id("io.github.takahirom.roborazzi") version "1.79.0" apply false
}

// #1300, #1309: expose named tokenizer and synthetic co-occurrence JVM evidence in existing CI.
// Do not change test selection, global test logging, or test outcomes.
project(":app") {
    tasks.withType<Test>().configureEach {
        val targetClasses = setOf(
            "nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaSentencePieceTest",
            "nl.atlas.gallery.featurepeople.social.CoOccurrenceGraphTest"
        )
        val testLogger = logger
        val testTaskPath = path

        addTestOutputListener(object : TestOutputListener {
            override fun onOutput(testDescriptor: TestDescriptor, outputEvent: TestOutputEvent) {
                val targetClass = testDescriptor.className ?: return
                if (targetClass in targetClasses) {
                    // Forward each complete event, including multiline skip diagnostics and benchmark samples.
                    testLogger.lifecycle(
                        "[$testTaskPath] $targetClass.${testDescriptor.name} ${outputEvent.destination}:\n" +
                            outputEvent.message
                    )
                }
            }
        })

        addTestListener(object : TestListener {
            override fun beforeSuite(suite: TestDescriptor) = Unit
            override fun afterSuite(suite: TestDescriptor, result: TestResult) = Unit
            override fun beforeTest(testDescriptor: TestDescriptor) = Unit

            override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {
                val targetClass = testDescriptor.className ?: return
                if (targetClass !in targetClasses) return

                val status = when (result.resultType) {
                    TestResult.ResultType.SUCCESS -> "PASSED"
                    TestResult.ResultType.SKIPPED -> "SKIPPED"
                    TestResult.ResultType.FAILURE -> "FAILED"
                }
                testLogger.lifecycle(
                    "[$testTaskPath] $targetClass.${testDescriptor.name}: $status"
                )
                result.exceptions.forEach { failure ->
                    testLogger.lifecycle(failure.stackTraceToString())
                }
            }
        })
    }
}
