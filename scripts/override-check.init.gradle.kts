// override-check.init.gradle.kts — the Gradle half of scripts/override-check.sh, which runs it; not run on its own.
//
// Reads every override with the override in place: removing the property fails configuration (#7529). For each
// override it collects what every dependency edge in the override's scope asks for, and compares that with the pin.
// An edge that asks for less than the pin means the override still lifts something. No such edge means removable.
//
// `requested` on an edge is what the declaring POM asked for, before any rule, so the Spring dependency-management
// plugin's own pick never counts as a request. Constraint edges are left out: a constraint asks for nothing.
//
// The scope of a constraint override is every configuration that carries our constraint edge. The detekt rules
// in the root build.gradle.kts have no edge, so their scope is named here as it is there.

import org.gradle.api.artifacts.component.ModuleComponentSelector
import org.gradle.api.artifacts.result.DependencyResult

data class Override(
    val property: String,
    val group: String,
    val names: Set<String>,
    // A resolutionStrategy rule on the detekt configurations, not a constraint.
    val detektRule: Boolean = false,
    // A substitution to another group: needed while anything still asks for the old coordinates.
    val substitution: Boolean = false,
)

val overrides =
    listOf(
        Override("freemarker.version", "org.freemarker", setOf("freemarker")),
        Override("lz4-detekt.version", "org.lz4", setOf("lz4-java"), detektRule = true, substitution = true),
        Override("guava-detekt.version", "com.google.guava", setOf("guava"), detektRule = true),
        Override("opentelemetry-detekt.version", "io.opentelemetry", setOf("opentelemetry-api", "opentelemetry-context"), detektRule = true),
        Override("objenesis.version", "org.objenesis", setOf("objenesis")),
        Override("scram.version", "com.ongres.scram", setOf("scram-client", "scram-common")),
    )

data class Request(val module: String, val version: String, val from: String, val where: String)

fun requestedVersion(selector: ModuleComponentSelector): String =
    selector.versionConstraint.let { it.strictVersion.ifEmpty { it.requiredVersion }.ifEmpty { it.preferredVersion } }

// The lower bound of a range such as [1.2,2.0); a plain version is its own lower bound.
fun lowerBound(version: String): String =
    if (version.startsWith("[") || version.startsWith("(")) version.drop(1).substringBefore(",").trim() else version

fun compareVersions(a: String, b: String): Int {
    val left = lowerBound(a).split('.', '-', '_')
    val right = lowerBound(b).split('.', '-', '_')
    for (i in 0 until maxOf(left.size, right.size)) {
        val x = left.getOrElse(i) { "0" }
        val y = right.getOrElse(i) { "0" }
        val nx = x.toBigIntegerOrNull()
        val ny = y.toBigIntegerOrNull()
        val c = if (nx != null && ny != null) nx.compareTo(ny) else x.compareTo(y)
        if (c != 0) return c
    }
    return 0
}

rootProject {
    tasks.register("overrideCheck") {
        description = "Reports which dependency overrides are still needed. Run through scripts/override-check.sh."
        notCompatibleWithConfigurationCache("walks the resolution results of every project")
        doLast {
            val root = project.rootProject
            val pins = overrides.associate { it.property to root.property(it.property).toString() }
            val scoped = overrides.associateWith { mutableListOf<Request>() }
            val inScope = overrides.associateWith { false }.toMutableMap()

            val configurations =
                listOf(Triple(root.path, "buildscript classpath", root.buildscript.configurations.getByName("classpath"))) +
                    root.allprojects.flatMap { p ->
                        p.configurations
                            .filter { it.isCanBeResolved && (it.name.endsWith("Classpath") || it.name.startsWith("detekt")) }
                            .map { Triple(p.path, it.name, it) }
                    }

            for ((path, name, configuration) in configurations) {
                val edges: Set<DependencyResult> =
                    try {
                        configuration.incoming.resolutionResult.allDependencies
                    } catch (e: Exception) {
                        println("override-check: warning: $path $name does not resolve: ${e.message?.lineSequence()?.first()}")
                        continue
                    }
                val where = if (path == ":") name else "$path:$name"
                val detektScope = name.startsWith("detekt") || path == ":detekt-rules"
                for (override in overrides) {
                    val matching =
                        edges.filter { edge ->
                            val selector = edge.requested as? ModuleComponentSelector
                            selector != null && selector.group == override.group && selector.module in override.names
                        }
                    if (matching.isEmpty()) continue
                    val scope =
                        if (override.detektRule) {
                            detektScope
                        } else {
                            matching.any { it.isConstraint && requestedVersion(it.requested as ModuleComponentSelector) == pins.getValue(override.property) }
                        }
                    if (!scope) continue
                    inScope[override] = true
                    matching.filterNot { it.isConstraint }.forEach { edge ->
                        val selector = edge.requested as ModuleComponentSelector
                        scoped.getValue(override) += Request(selector.module, requestedVersion(selector), edge.from.id.displayName, where)
                    }
                }
            }

            for (override in overrides) {
                val pin = pins.getValue(override.property)
                val requests = scoped.getValue(override)
                val below =
                    if (override.substitution) requests else requests.filter { compareVersions(it.version, pin) < 0 }
                val label = override.property.padEnd(30)
                when {
                    below.isNotEmpty() -> {
                        val lowest = below.minWith { a, b -> compareVersions(a.version, b.version) }
                        val more = below.map { it.where }.distinct().size - 1
                        val elsewhere = if (more > 0) ", and in $more more configuration(s)" else ""
                        println(
                            "gradle  $label needed     ${override.group}:${lowest.module} ${lowest.version} -> $pin, " +
                                "asked by ${lowest.from} in ${lowest.where}$elsewhere",
                        )
                    }
                    !inScope.getValue(override) ->
                        println("gradle  $label removable  no configuration resolves ${override.group}:${override.names.joinToString(",")} under the override")
                    requests.isEmpty() ->
                        println("gradle  $label removable  nothing asks for ${override.group}:${override.names.joinToString(",")} where the override applies")
                    else -> {
                        val highest = requests.maxWith { a, b -> compareVersions(a.version, b.version) }
                        val lowest = requests.minWith { a, b -> compareVersions(a.version, b.version) }
                        println("gradle  $label removable  every request is at or above $pin (lowest ${lowest.version}, highest ${highest.version})")
                    }
                }
            }
        }
    }
}
