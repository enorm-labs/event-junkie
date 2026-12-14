package de.norm.events.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtModifierListOwner
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtPrimaryConstructor
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType
import java.nio.file.FileSystems
import java.nio.file.Path

/**
 * Reports a `@Suppress` of a detekt rule that the config or the annotated code makes dead (#6351):
 *
 * - the file matches the rule's `excludes` in the detekt config, and none of its `includes`;
 * - `LongParameterList` on a data class, or its primary constructor, with nothing else in the class for the rule to
 *   measure, while `ignoreDataClasses` is on.
 *
 * The rule reads the other rules' settings from the root of the merged config, found through [Config.parent], so it
 * keeps no copy of them. A name that no rule set holds, such as `UNCHECKED_CAST`, is the compiler's and is skipped.
 * A suppression the code grew out of is `scripts/stale-suppressions.py`'s to find (#6350).
 *
 * The globs are matched against the file's path as detekt gives it to a rule. A glob that starts with `**` matches it
 * whether detekt itself matches relative or absolute paths; one anchored at a module directory may not.
 */
class DeadSuppression(
    config: Config
) : Rule(config, "A @Suppress of a detekt rule that the config or the annotated code makes dead.") {
    override fun visit(root: KtFile) {
        super.visit(root)
        // Detekt's root has no parent. `Config.empty` stands in for one in tests, and is its own parent.
        val rootConfig = generateSequence(config) { it.parent?.takeUnless { parent -> parent === it || parent === Config.empty } }.last()
        val path = Entity.from(root).location.path
        root
            .collectDescendantsOfType<KtAnnotationEntry>()
            .filter { it.shortName?.asString() in SUPPRESS_ANNOTATIONS }
            .forEach { entry ->
                entry.suppressedNames().forEach { name ->
                    val ruleConfig = rootConfig.ruleConfig(name) ?: return@forEach
                    deadReason(name, ruleConfig, path, entry)?.let { report(Finding(Entity.from(entry), "@Suppress(\"$name\") is dead: $it.")) }
                }
            }
    }

    private fun deadReason(
        name: String,
        ruleConfig: Config,
        path: Path,
        entry: KtAnnotationEntry
    ): String? {
        val excludes = ruleConfig.strings(Config.EXCLUDES_KEY)
        val includes = ruleConfig.strings(Config.INCLUDES_KEY)
        val excludedBy = excludes.firstOrNull { path.matches(it) }
        return when {
            excludedBy != null && includes.none { path.matches(it) } -> {
                "the detekt config excludes $excludedBy from $name"
            }

            name == LONG_PARAMETER_LIST && ruleConfig.valueOrNull("ignoreDataClasses", Boolean::class) == true && entry.onBareDataClass() -> {
                "$name ignores data classes"
            }

            else -> {
                null
            }
        }
    }

    private fun KtAnnotationEntry.suppressedNames(): List<String> =
        valueArguments
            .mapNotNull { it.getArgumentExpression() as? KtStringTemplateExpression }
            .filterNot { it.hasInterpolation() }
            .map { it.entries.joinToString("") { part -> part.text } }
            .map { it.substringAfterLast(':').substringAfterLast('.') }

    /** The rule's sub-config, from whichever rule set holds it; null for a name detekt does not know. */
    private fun Config.ruleConfig(name: String): Config? =
        subConfigKeys()
            .map { subConfig(it) }
            .firstOrNull { name in it.subConfigKeys() }
            ?.subConfig(name)

    private fun KtAnnotationEntry.onBareDataClass(): Boolean {
        val dataClass =
            when (val owner = getStrictParentOfType<KtModifierListOwner>()) {
                is KtPrimaryConstructor -> owner.getContainingClassOrObject() as? KtClass
                is KtClass -> owner
                else -> null
            }
        if (dataClass?.isData() != true) return false
        val body = dataClass.body ?: return true
        return body.collectDescendantsOfType<KtNamedFunction>().isEmpty() &&
            body.collectDescendantsOfType<KtSecondaryConstructor>().isEmpty() &&
            body.collectDescendantsOfType<KtClassOrObject>().isEmpty()
    }

    private fun Config.strings(key: String): List<String> = valueOrNull(key, List::class).orEmpty().map { it.toString() }

    private fun Path.matches(glob: String): Boolean = FileSystems.getDefault().getPathMatcher("glob:$glob").matches(this)

    private companion object {
        const val LONG_PARAMETER_LIST = "LongParameterList"
        val SUPPRESS_ANNOTATIONS = setOf("Suppress", "SuppressWarnings")
    }
}
