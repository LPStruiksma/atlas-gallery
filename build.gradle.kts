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

        // #1506: expose complete raw JUnit XML reports for named synthetic Shared Albums JVM classes
        // in existing :app:testDebugUnitTest CI logs, distinguishing execution vs UP-TO-DATE/FROM-CACHE.
        // Do not fail unrelated builds when the classes are absent on main before the consumer lands.
        if (testTaskPath == ":app:testDebugUnitTest") {
            val xmlTargetClasses = listOf(
                "nl.atlas.gallery.featuresharedalbums.adapter.RealProviderAdapterTest",
                "nl.atlas.gallery.featuresharedalbums.adapter.SelectedContentTest"
            )
            val junitXmlDir = reports.junitXml.outputLocation
            project.gradle.taskGraph.afterTask(org.gradle.api.Action<org.gradle.api.Task> {
                if (this.path != testTaskPath) return@Action
                val taskState = this.state
                val executionMode = when {
                    taskState.failure != null -> "FAILED"
                    taskState.skipped -> taskState.skipMessage ?: "SKIPPED"
                    taskState.didWork -> "EXECUTED"
                    else -> "NO-WORK"
                }
                testLogger.lifecycle(
                    "[$testTaskPath] JUNIT_XML_TASK_STATE executionMode=$executionMode didWork=${taskState.didWork} skipped=${taskState.skipped} skipMessage=${taskState.skipMessage} failure=${taskState.failure?.javaClass?.name}"
                )
                val reportDir = junitXmlDir.get().asFile
                for (targetClass in xmlTargetClasses) {
                    val xmlFile = reportDir.resolve("TEST-$targetClass.xml")
                    if (!xmlFile.isFile) {
                        testLogger.lifecycle(
                            "[$testTaskPath] JUNIT_XML_ABSENT class=$targetClass path=${xmlFile.path} executionMode=$executionMode"
                        )
                        continue
                    }
                    val rawXml = xmlFile.readText(Charsets.UTF_8).trimEnd()
                    testLogger.lifecycle(
                        "[$testTaskPath] BEGIN_JUNIT_XML class=$targetClass path=${xmlFile.path} executionMode=$executionMode\n" +
                            "$rawXml\n" +
                            "[$testTaskPath] END_JUNIT_XML class=$targetClass"
                    )
                }
            })
        }
    }
}
