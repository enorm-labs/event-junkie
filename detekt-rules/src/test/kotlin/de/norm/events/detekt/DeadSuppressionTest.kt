package de.norm.events.detekt

import dev.detekt.api.Finding
import dev.detekt.test.TestConfig
import dev.detekt.test.lint
import dev.detekt.test.utils.compileForTest
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText
import kotlin.test.Test

class DeadSuppressionTest {
    // A real file: the in-memory compile keeps only the file name, and the excludes match directories.
    @TempDir
    lateinit var repo: Path

    @Test
    fun `reports a suppression of a rule the config excludes for test sources`() {
        val findings =
            lint(
                TEST_PATH,
                """
                @Suppress("LongParameterList")
                fun event(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int) = Unit
                """
            )

        findings shouldHaveSize 1
        findings.single().message shouldContain "excludes **/test/** from LongParameterList"
    }

    @Test
    fun `reports every dead name in one annotation, prefixed or not`() {
        val findings =
            lint(
                TEST_PATH,
                """
                @Suppress("detekt:LongParameterList", "complexity:LongMethod", "coroutines:SuspendFunSwallowedCancellation")
                suspend fun f() = Unit
                """
            )

        findings shouldHaveSize 2
    }

    @Test
    fun `reports a file-level suppression`() {
        lint(TEST_PATH, """@file:Suppress("SuspendFunSwallowedCancellation")""") shouldHaveSize 1
    }

    @Test
    fun `keeps a suppression the rule's includes win back`() {
        val root = rootConfig(lpl = mapOf("excludes" to listOf("**/test/**"), "includes" to listOf("**/fixtures/**")))
        val path = "events-core/src/test/kotlin/fixtures/Builders.kt"

        lint(path, """@Suppress("LongParameterList") fun f() = Unit""", root).shouldBeEmpty()
    }

    @Test
    fun `keeps a suppression in main sources`() {
        lint(MAIN_PATH, """@Suppress("LongParameterList", "SuspendFunSwallowedCancellation") fun f() = Unit""").shouldBeEmpty()
    }

    @Test
    fun `reports LongParameterList on a data class or its constructor`() {
        val findings =
            lint(
                MAIN_PATH,
                """
                @Suppress("LongParameterList")
                data class Params(val a: Int, val b: Int)

                data class Other @Suppress("LongParameterList") constructor(val a: Int, val b: Int) {
                    val sum get() = a + b
                }
                """
            )

        findings shouldHaveSize 2
        findings.first().message shouldContain "ignores data classes"
    }

    @Test
    fun `keeps LongParameterList on a data class that has a function to measure`() {
        lint(
            MAIN_PATH,
            """
            @Suppress("LongParameterList")
            data class Params(val a: Int) {
                fun copyWith(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int) = Unit
            }
            """
        ).shouldBeEmpty()
    }

    @Test
    fun `keeps LongParameterList on a data class when the config measures data classes`() {
        val root = rootConfig(lpl = mapOf("ignoreDataClasses" to false))

        lint(MAIN_PATH, """@Suppress("LongParameterList") data class Params(val a: Int)""", root).shouldBeEmpty()
    }

    @Test
    fun `ignores compiler names and annotations written inside strings`() {
        lint(
            TEST_PATH,
            """
            @Suppress("UNCHECKED_CAST", "unused")
            val code = ${"\"\"\""}@Suppress("LongParameterList") fun f() = Unit${"\"\"\""}
            """
        ).shouldBeEmpty()
    }

    @Test
    fun `reports nothing when the root config holds no rule sets`() {
        val rule = DeadSuppression(TestConfig())
        rule.lint(compile(TEST_PATH, """@Suppress("LongParameterList") fun f() = Unit""")).shouldBeEmpty()
    }

    private fun lint(
        path: String,
        code: String,
        root: TestConfig = rootConfig()
    ): List<Finding> {
        val rule = DeadSuppression(root.subConfig("event-junkie").subConfig("DeadSuppression"))
        return rule.lint(compile(path, code))
    }

    private fun compile(
        path: String,
        code: String
    ) = compileForTest(repo.resolve(path).createParentDirectories().apply { writeText(code.trimIndent()) })

    private fun rootConfig(lpl: Map<String, Any> = mapOf("excludes" to listOf("**/test/**"), "ignoreDataClasses" to true)) =
        TestConfig(
            "complexity" to mapOf("LongParameterList" to lpl, "LongMethod" to mapOf("active" to true)),
            "coroutines" to mapOf("SuspendFunSwallowedCancellation" to mapOf("excludes" to listOf("**/test/**"))),
            "event-junkie" to mapOf("DeadSuppression" to mapOf("active" to true))
        )

    private companion object {
        const val TEST_PATH = "events-bff/src/test/kotlin/de/norm/events/FooTest.kt"
        const val MAIN_PATH = "events-bff/src/main/kotlin/de/norm/events/Foo.kt"
    }
}
