import com.github.jk1.license.filter.DependencyFilter
import com.github.jk1.license.filter.LicenseBundleNormalizer
import com.github.jk1.license.render.InventoryHtmlReportRenderer
import com.github.jk1.license.render.JsonReportRenderer
import com.github.jk1.license.render.ReportRenderer
import dev.detekt.gradle.Detekt
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.springframework.boot.gradle.dsl.SpringBootExtension
import org.springframework.boot.gradle.tasks.bundling.BootJar
import org.springframework.boot.gradle.tasks.run.BootRun

// Plugins drag an old FreeMarker (Kover) and an old Jackson 2, jsoup and Guava (Dependency-Check) onto
// the plugin classpath, where no BOM reaches; see gradle.properties.
buildscript {
    dependencies {
        constraints {
            classpath("org.freemarker:freemarker:${property("freemarker.version")}")
            classpath("com.fasterxml.jackson.core:jackson-databind:${property("jackson-buildscript-2.version")}")
            classpath("org.jsoup:jsoup:${property("jsoup.version")}")
            classpath("com.google.guava:guava:${property("guava-buildscript.version")}")
            classpath("org.json:json:${property("org-json-buildscript.version")}")
        }
    }
}

plugins {
    kotlin("jvm") apply false
    kotlin("plugin.spring") apply false
    id("org.springframework.boot") apply false
    id("io.spring.dependency-management") apply false
    id("org.jetbrains.kotlinx.kover")
    id("org.jlleitschuh.gradle.ktlint") apply false
    id("dev.detekt") apply false
    id("io.github.ben-manes.versions")
    id("org.owasp.dependencycheck")
    id("com.github.jk1.dependency-license-report")
}

// The full commit sha, stamped into build-info.properties, so the footer link and `git log` both work from it.
// `providers.exec`, not the `gradle-git-properties` plugin, whose configuration-time git call breaks the configuration cache.
// GITHUB_SHA first, because it is exact in CI. "unknown" lets a build from a tarball with no .git directory pass.
val gitCommit: Provider<String> =
    providers
        .environmentVariable("GITHUB_SHA")
        .orElse(
            providers
                .exec { commandLine("git", "rev-parse", "HEAD") }
                .standardOutput
                .asText
                .map { it.trim() }
        ).orElse("unknown")

/**
 * Per-module line-coverage floors for `koverVerify`, in one place so the whole policy reads at a glance.
 *
 * events-importer gets the most headroom: it is the largest module and grows by one venue per PR.
 * The aggregate floor is at the bottom of this file.
 */
fun koverVerificationFloor(module: String): Int? =
    when (module) {
        "events-core" -> 95
        "events-bff" -> 92
        "events-importer" -> 90
        else -> null
    }

/**
 * Whether a Kotlin compiler warning fails the build: off locally, on in CI (`-PwarningsAsErrors` from `build-backend.yml`).
 *
 * Off locally because unbidden warnings arrive with a Kotlin or Boot bump, and a red local build punishes whoever bumps.
 * A bare `-PwarningsAsErrors` (Gradle passes `""`) enables it, and `=false` disables it.
 * It does not cover the build scripts, which Gradle's Kotlin DSL compiles.
 */
val warningsAsErrors: Provider<Boolean> =
    providers
        .gradleProperty("warningsAsErrors")
        .map { it.isBlank() || it.toBooleanStrict() }
        .orElse(false)

subprojects {
    group = "de.norm"
    // `version` is not assigned here: CI passes `-Pversion=…` from `scripts/version.sh` (ADR-032).
    // An assignment would silently win over the flag, and the footer would show a stale number. See docs/LEGAL.md §4.2.

    apply(plugin = "org.jlleitschuh.gradle.ktlint") // Version should be inherited from parent
    apply(plugin = "dev.detekt")
    apply(plugin = "org.jetbrains.kotlinx.kover")

    repositories {
        mavenCentral()
    }

    // Two runtime-classpath files change on every run and mean nothing to a test's outcome. `build-info.properties`
    // carries `build.time`, and Spring Modulith writes `application-modules.json` during the test run.
    // Either one in the cache key makes the Boot modules' `test` re-run on every invocation.
    normalization {
        runtimeClasspath {
            ignore("META-INF/build-info.properties")
            ignore("META-INF/spring-modulith/application-modules.json")
        }
    }

    configure<KtlintExtension> {
        // The ktlint engine, not the Gradle plugin: https://github.com/pinterest/ktlint/releases
        version = "1.8.0"
    }

    // ktlint and detekt each run on the Kotlin compiler they were built against. The Boot plugin raises every
    // `org.jetbrains.kotlin` artifact to the project's version, tool classpaths included, and that breaks both.
    // Added after evaluation, so this rule runs after dependency management's own.
    afterEvaluate {
        configurations.matching { it.name.startsWith("ktlint") || it.name.startsWith("detekt") }.configureEach {
            resolutionStrategy.eachDependency {
                if (requested.group == "org.jetbrains.kotlin") useVersion(requested.version!!)
            }
        }
        // The Kotlin analysis API under detekt brings CVE-affected lz4, Guava and OpenTelemetry; see gradle.properties.
        // `:detekt-rules` gets it through detekt-test as well, on its test classpaths.
        configurations.matching { it.name.startsWith("detekt") || project.path == ":detekt-rules" }.configureEach {
            resolutionStrategy.eachDependency {
                when {
                    requested.group == "org.lz4" && requested.name == "lz4-java" ->
                        useTarget("at.yawk.lz4:lz4-java:${property("lz4-detekt.version")}")
                    requested.group == "com.google.guava" && requested.name == "guava" ->
                        useVersion(property("guava-buildscript.version").toString())
                    requested.group == "io.opentelemetry" && requested.name in setOf("opentelemetry-api", "opentelemetry-context") ->
                        useVersion(property("opentelemetry-detekt.version").toString())
                }
            }
        }
    }

    // This repository's detekt rules, on every module's classpath, :detekt-rules included. That is not a cycle:
    // `detekt` consumes the jar, and building the jar does not consume `detekt`.
    // Without them detekt rejects the `event-junkie` section of `detekt.yml` as misspelled.
    dependencies {
        add("detektPlugins", project(":detekt-rules"))
    }

    configure<dev.detekt.gradle.extensions.DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.file("detekt.yml"))
    }
    tasks.withType<Detekt>().configureEach {
        reports {
            html.required.set(true)
            checkstyle.required.set(false)
            // SARIF reports are uploaded to GitHub Code Scanning for inline PR annotations
            sarif.required.set(true)
            // Markdown reports are used by CI to post detekt metrics to the job summary
            markdown.required.set(true)
        }
    }

    // The Kover exclusions every module shares. Filters do not propagate between projects or into the aggregate,
    // so they are configured per module here. Both match classes with no executable logic: `*Module` the Modulith
    // package markers (`*` spans package segments), `*Fixtures` the test-fixture factories.
    configure<kotlinx.kover.gradle.plugin.dsl.KoverProjectExtension> {
        reports {
            filters {
                excludes {
                    classes(
                        "de.norm.events.*Module",
                        "de.norm.events.*Fixtures"
                    )
                }
            }

            // Floors, not targets: below each module's number, so one uncovered line does not fail `check`.
            // They catch a material regression, such as a feature with no tests or a test class that stopped running.
            // Raise one when a module has held above it for a while, never in the PR that pushes the number up.
            koverVerificationFloor(name)?.let { floor ->
                verify {
                    rule("Line coverage of $name must not fall below $floor%") {
                        minBound(floor)
                    }
                }
            }
        }
    }

    // META-INF/build-info.properties in every Boot app. `GET /meta` and `/actuator/info` read the one bean it creates,
    // so they cannot disagree. See docs/LEGAL.md §4.3.
    plugins.withId("org.springframework.boot") {
        configure<SpringBootExtension> {
            buildInfo {
                // `build.time` stays at Boot's default, although it keeps `bootBuildInfo` and `jar` never up-to-date.
                // Excluding it nulls the documented `buildTime` of `GET /meta`, and an operator needs that more than
                // byte-identical jars. On Boot 4 only `excludes.add("time")` drops it: `time = null` means `Instant.now()`.
                properties {
                    additional.put("commit", gitCommit)
                }
            }
        }
    }

    // Explodes the Boot jar into the layered layout the Dockerfiles copy (#426). In Gradle, not in an image builder
    // stage, so the image build does no build work and one runner emits both architectures without a matrix.
    // `--application-filename` pins the jar's name, so the Dockerfile's ENTRYPOINT does not track the version.
    plugins.withId("org.springframework.boot") {
        val layersDir = layout.buildDirectory.dir("docker")
        val bootJarFile = tasks.named<BootJar>("bootJar").flatMap { it.archiveFile }
        // Resolved on the project: inside `register` the receiver is the task, and `the<JavaToolchainService>()`
        // there fails with "Extension … does not exist", which reads like a plugin-ordering problem and is not one.
        val launcher = the<JavaToolchainService>().launcherFor(the<JavaPluginExtension>().toolchain)

        tasks.register<JavaExec>("bootJarLayers") {
            group = "distribution"
            description = "Extracts the Boot jar into build/docker/ as the layers the Dockerfile copies."

            inputs.file(bootJarFile).withPropertyName("bootJar")
            outputs.dir(layersDir).withPropertyName("layers")

            javaLauncher = launcher
            classpath = files(bootJarFile)
            // `-Djarmode=tools` runs Boot's extractor instead of the app. `mainClass` is unused then, but Gradle requires one.
            mainClass = "org.springframework.boot.loader.launch.JarLauncher"
            jvmArgs("-Djarmode=tools")
            argumentProviders.add(
                CommandLineArgumentProvider {
                    listOf(
                        "extract",
                        "--layers",
                        // Refuses a non-empty destination otherwise, so a rebuild would fail.
                        "--force",
                        "--application-filename", "application.jar",
                        "--destination", layersDir.get().asFile.absolutePath
                    )
                }
            )
        }
    }

    // Every Kotlin compilation, `test` included: a warning in a test is the same signal.
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            allWarningsAsErrors = warningsAsErrors
        }
    }

    // Netty uses native libraries via System.loadLibrary() which requires explicit opt-in
    // on Java 22+. Without this flag, the JVM emits warnings and will block access in a
    // future release. See: https://openjdk.org/jeps/472
    tasks.withType<Test> {
        jvmArgs("--enable-native-access=ALL-UNNAMED")
        // Measured, not guessed (#975): the importer suite hits G1 evacuation failures at 1g and 2g, and runs clean at 3g.
        // `-Xmx` is a ceiling, not a reservation, so one shared value costs `events-bff` nothing.
        maxHeapSize = "3g"
        // A failed assertion's message, not only its line: CI does not upload the XML report that carries it (#272).
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
    tasks.withType<JavaExec> {
        jvmArgs("--enable-native-access=ALL-UNNAMED")
    }

    // Each module's `ModularityTests` asserts its own diagram under `docs/architecture/` (#1721). One document per
    // module, because `test --parallel` makes three tasks writing one file a race.
    // In `afterEvaluate`: the module's build file applies the Java plugin later, and `plugins.withId("java")` fires
    // before `SourceSetContainer` is registered.
    if (name in listOf("events-core", "events-bff", "events-importer")) {
        afterEvaluate {
            val document = rootProject.layout.projectDirectory.file("docs/architecture/modules-$name.md")

            // Resolved here, on the project. Inside `tasks.register`'s block the receiver is the
            // task, so `extensions` there is the task's own and holds no SourceSetContainer.
            val testSourceSet = extensions.getByType<SourceSetContainer>().named("test").get()

            // An input, or a hand edit to the document leaves `test` UP-TO-DATE and the assertion never runs on it.
            tasks.named<Test>("test") {
                inputs
                    .file(document)
                    .withPropertyName("module-diagram-document")
                    .withPathSensitivity(PathSensitivity.RELATIVE)
            }

            // The same test, told to write instead of compare, so the output cannot disagree with what
            // the build then asserts. `updateModuleDiagrams` at the root runs all three.
            tasks.register<Test>("updateModuleDiagram") {
                group = "documentation"
                description = "Regenerate docs/architecture/modules-$name.md from this module's structure."

                testClassesDirs = testSourceSet.output.classesDirs
                classpath = testSourceSet.runtimeClasspath
                useJUnitPlatform()
                filter { includeTestsMatching("de.norm.events.ModularityTests") }
                systemProperty("updateModuleDiagram", "true")

                // It writes a file Gradle does not know it writes, so a second run must not be skipped.
                outputs.upToDateWhen { false }
            }
        }
    }
    // `bootRun` works in the module directory, and `compose.yaml` is at the repository root, so Docker Compose
    // support is given the root file. A system property, not `args`: `--args=` replaces configured arguments,
    // and the `--spring.docker.compose.file` that `scripts/dev-env.sh` passes still outranks it.
    tasks.withType<BootRun>().configureEach {
        systemProperty("spring.docker.compose.file", rootProject.file("compose.yaml").absolutePath)
    }
}

// The aggregate coverage report. `:detekt-rules` never runs in production, so it stays out of the headline number.
dependencies {
    subprojects.filter { it.path != ":detekt-rules" }.forEach { kover(project(it.path)) }
}

// Per-module filters do not reach the aggregate, so the shared patterns and events-core's domain data classes
// repeat here. The data classes are named exactly, so the `*Entity` persistence classes stay measured.
kover {
    reports {
        filters {
            excludes {
                classes(
                    "de.norm.events.artist.Artist",
                    "de.norm.events.genretag.GenreTag",
                    "de.norm.events.promoter.Promoter",
                    "de.norm.events.venue.Venue",
                    "de.norm.events.*Module",
                    "de.norm.events.*Fixtures"
                )
            }
        }

        // Not above the importer's floor: the aggregate is a weighted average that module dominates.
        // CI's `mi-kas/kover-report` comment uses the same `min-coverage-overall`, so keep the two in step.
        verify {
            rule("Aggregate line coverage must not fall below 90%") {
                minBound(90)
            }
        }
    }
}

tasks.register("updateModuleDiagrams") {
    group = "documentation"
    description = "Regenerate every docs/architecture/modules-*.md from the module structure."
    dependsOn(
        ":events-core:updateModuleDiagram",
        ":events-bff:updateModuleDiagram",
        ":events-importer:updateModuleDiagram"
    )
}

// A task run writes `gradle-wrapper.properties` from these values and from its arguments, whatever the
// file said before, so a `retries=` edited only in the file is back at 0 after the next bump (#4518).
tasks.wrapper {
    retries = 3
}

// The `ijhttp` CLI against a running importer (`scripts/dev-env.sh up importer`). CI runs it in `http-test.yml`,
// which installs `ijhttp` before any Gradle call: the lookup below runs while the build configures.
// `dev-seed.http` and `event-sources.http` are left out: they trigger imports, which scrape venue sites (ADR-007).
// `events.http` is left out because it needs a venue, artist and promoter that no file leaves behind.
tasks.register<Exec>("httpTest") {
    group = "verification"
    description = "Runs IntelliJ HTTP Client .http files against the local importer (requires ijhttp CLI and a running importer on port 8081)"
    workingDir = file("http")

    // Resolve the absolute path to ijhttp so that Gradle's Exec task can find it
    // even when /opt/homebrew/bin is not on the JVM's default PATH.
    val ijhttpPath =
        providers
            .exec {
                commandLine("bash", "-lc", "which ijhttp")
            }.standardOutput.asText
            .map { it.trim() }

    commandLine(
        ijhttpPath.get(),
        "--env-file",
        "http-client.env.json",
        "--env",
        "local",
        "-L",
        "VERBOSE",
        // Any order, any number of runs: every file deletes the rows it creates. A `punk` genre tag survives,
        // because genre tags have no delete endpoint, and nothing asserts on it.
        "importer/health-and-openapi.http",
        "importer/venues.http",
        "importer/artists.http",
        "importer/promoters.http",
        "importer/genre-tags.http",
        "importer/data-quality.http",
        "importer/full-lifecycle.http"
    )
}

// OWASP Dependency-Check: `./gradlew dependencyCheckAggregate`, one report for every subproject.
// Both CI workflows upload `build/reports/dependency-check/` behind a `hashFiles` guard that skips silently,
// so keep them in step with the report path.
dependencyCheck {
    // `scanProjects` stays unset, which scans every project. The plugin matches `project.path` (`:events-core`),
    // so a list of names matches nothing and reports "Dependencies Scanned: 0" while the build stays green.
    //
    // `:detekt-rules` compiles against detekt's API, so its `compileOnly` classpath holds build-agent artifacts only.
    // Skipping `compileOnly` everywhere would narrow the scan of the modules that ship. Matched by `project.path`.
    skipProjects = listOf(":detekt-rules")
    // Boot adds the dev-only jars to `runtimeClasspath` and `developmentOnly`. `productionRuntimeClasspath`, which
    // `bootJar` packages, is still scanned. The rest are build-tool classpaths with old Kotlin and logging copies
    // that never ship, so a CVE in detekt or ktlint goes unreported here, and Dependabot still watches them.
    // Matching is exact, with no globbing: a renamed tool configuration rejoins the scan silently. Add nothing that ships.
    skipConfigurations =
        listOf(
            "runtimeClasspath",
            "developmentOnly",
            "detekt",
            "detektPlugins",
            "ktlint",
            "ktlintBaselineReporter",
            "ktlintReporter",
            "ktlintRuleset",
            "kotlinAbiValidationCompatClasspath",
            "kotlinBuildToolsApiClasspath",
            "kotlinCompilerClasspath",
            "kotlinCompilerPluginClasspathMain",
            "kotlinCompilerPluginClasspathTest",
            "kotlinKlibCommonizerClasspath",
            "kotlinScriptDef",
            "testKotlinScriptDef"
        )
    // JSON so a gate can assert the scan enumerated something: a scan of nothing passes `failBuildOnCVSS` (#1087).
    formats = listOf("HTML", "SARIF", "JSON")
    failBuildOnCVSS = 7.0f
    suppressionFile = "owasp-suppressions.xml"
    // The NVD API rate-limits a client without a key. NVD_API_KEY locally, an Actions secret in CI.
    nvd.apiKey = System.getenv("NVD_API_KEY") ?: ""
    // With the data directory cached in CI, most runs skip the NVD update. The API often rate-limits or answers 503.
    nvd.validForHours = 24
}

// The licence of every shipped JVM dependency, as JSON for the frontend's /legal/notices page.
// `./gradlew generateLicenseReport`, then `npm run generate:notices` in events-frontend. See docs/LEGAL.md §9.
licenseReport {
    // Only what ships, the classpath `bootJar` packages: `runtimeClasspath` also holds `developmentOnly` (#1112).
    // `events-core` has no such configuration and is skipped; the Boot modules' trees reach its dependencies.
    configurations = arrayOf("productionRuntimeClasspath")

    // `:detekt-rules` ships nothing, so detekt's own licence on the public notices page would be noise.
    projects = arrayOf(project) + subprojects.filter { it.path != ":detekt-rules" }.toTypedArray()

    // The explicit type arguments are load-bearing. The plugin's classes are Groovy, so a bare `arrayOf(...)`
    // infers the intersection `ReportRenderer & GroovyObject` and warns; language version 2.3 makes it an error (KTLC-13).
    renderers =
        arrayOf<ReportRenderer>(
            JsonReportRenderer("licenses.json", false),
            InventoryHtmlReportRenderer("licenses.html")
        )

    // Folds the many spellings of one licence ("Apache 2", …) into one bundle, so the notices page groups correctly.
    filters = arrayOf<DependencyFilter>(LicenseBundleNormalizer())

    // `./gradlew checkLicense`. An allow-list, unlike the CI deny-list in dependency-review.yml: an unknown licence
    // in a tree we resolve stops the build. npm has its own list, config/allowed-licenses-npm.json; change both together.
    allowedLicensesFile = file("config/allowed-licenses-jvm.json")
}
