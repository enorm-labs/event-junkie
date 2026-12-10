package de.norm.events.detekt

import dev.detekt.api.Config
import dev.detekt.api.Rule
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotBeEmpty
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension
import kotlin.test.Test

class EventJunkieRuleSetProviderTest {
    @Test
    fun `the provider registers every rule in the package`() {
        val registered =
            EventJunkieRuleSetProvider()
                .instance()
                .rules
                .values
                .map { it(Config.empty).javaClass }

        val declared = ruleClassesBesideProvider()

        declared.shouldNotBeEmpty()
        registered shouldContainExactlyInAnyOrder declared
    }

    // Walks the compiled classes, so a rule added to the package without a provider entry fails here.
    private fun ruleClassesBesideProvider(): List<Class<*>> {
        val provider = EventJunkieRuleSetProvider::class.java
        val root =
            Path.of(
                provider.protectionDomain.codeSource.location
                    .toURI()
            )
        val packageDir = root.resolve(provider.packageName.replace('.', '/'))
        return Files.list(packageDir).use { files ->
            files
                .filter { it.extension == "class" }
                .map { Class.forName("${provider.packageName}.${it.nameWithoutExtension}", false, provider.classLoader) }
                .filter { Rule::class.java.isAssignableFrom(it) && !Modifier.isAbstract(it.modifiers) }
                .toList()
        }
    }
}
