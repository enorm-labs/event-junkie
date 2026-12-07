plugins {
    kotlin("jvm")
    kotlin("plugin.spring")
    id("io.spring.dependency-management")
    `java-library`
    `maven-publish`
    `java-test-fixtures`
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(property("java.version").toString().toInt())
    }
    withSourcesJar()
}

repositories {
    mavenCentral()
}

// No Boot plugin here, so no Boot BOM: Modulith's transitives choose versions, and the CVE scan reads them too.
// Importing the Boot BOM forces its Kotlin onto the compiler-plugin classpath, and `compileKotlin` fails.
// To lift a Spring Framework CVE, import `org.springframework:spring-framework-bom`, which manages `spring-*` only.
dependencyManagement {
    imports {
        mavenBom("org.springframework.modulith:spring-modulith-bom:${property("spring-modulith.version")}")
    }
}

dependencies {
    // Spring Modulith
    api("org.springframework.modulith:spring-modulith-starter-core")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")

    // `ModuleDiagram` in the fixtures reads `ApplicationModules` from `spring-modulith-core`, which only
    // `starter-test` brings, and the fixtures do not see test dependencies.
    testFixturesImplementation("org.springframework.modulith:spring-modulith-core")

    // `@JsonValue` on the slug enums, so the importer's API and the BFF's OpenAPI document carry the slug.
    compileOnly("com.fasterxml.jackson.core:jackson-annotations:${property("jackson-annotations.version")}")

    implementation("io.github.oshai:kotlin-logging-jvm:${property("kotlin-logging.version")}")

    testImplementation(kotlin("test"))

    // DomainClassDiagramTest reflects on the domain classes. Declared at the Kotlin plugin's version,
    // because the transitive one is older than the stdlib it would reflect on.
    testImplementation(kotlin("reflect"))

    testImplementation("io.kotest:kotest-assertions-core:${property("kotest.version")}")

    // Property tests for the money scale, under JUnit 5 through `checkAll`.
    testImplementation("io.kotest:kotest-property:${property("kotest.version")}")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xstrict-equality-for-structural-classes")
    }
    jvmToolchain(property("java.version").toString().toInt())
}

tasks.test {
    useJUnitPlatform()

    // SchemaConfigurationTest reads the sibling modules' sources, so they are inputs: otherwise a change there leaves
    // this task UP-TO-DATE and the guard never runs on it. RELATIVE keeps the build cache usable across machines.
    listOf("events-bff", "events-importer").forEach { module ->
        inputs
            .files(fileTree(rootProject.layout.projectDirectory.dir("$module/src/main")))
            .withPropertyName("$module-main-sources")
            .withPathSensitivity(PathSensitivity.RELATIVE)
    }

    // DomainClassDiagramTest asserts on this document for the same reason, and an edit to it alone
    // would otherwise leave the task UP-TO-DATE with the diagram it guards already wrong.
    inputs
        .file(rootProject.layout.projectDirectory.file("docs/DATA_MODEL.md"))
        .withPropertyName("data-model-document")
        .withPathSensitivity(PathSensitivity.RELATIVE)

    // PostgresTestImageTest holds the test image equal to compose.yaml's and scans every module's
    // sources for a literal tag (#4222), so a Dependabot bump or a new migration test reruns it.
    inputs
        .file(rootProject.layout.projectDirectory.file("compose.yaml"))
        .withPropertyName("compose-file")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    listOf("events-bff", "events-importer").forEach { module ->
        inputs
            .files(fileTree(rootProject.layout.projectDirectory.dir("$module/src/test")))
            .withPropertyName("$module-test-sources")
            .withPathSensitivity(PathSensitivity.RELATIVE)
    }
}

// The one command that rewrites the diagram in docs/DATA_MODEL.md. It is the same test, told to
// write instead of fail, so the output cannot disagree with what the build then asserts.
tasks.register<Test>("updateDataModelDiagram") {
    group = "documentation"
    description = "Regenerate the domain class diagram in docs/DATA_MODEL.md from the domain classes."

    testClassesDirs =
        sourceSets.test
            .get()
            .output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter { includeTestsMatching("de.norm.events.DomainClassDiagramTest") }
    systemProperty("updateDataModelDiagram", "true")

    // It writes a file Gradle does not know it writes, so a second run must not be skipped.
    outputs.upToDateWhen { false }
}

// The plain domain data classes carry no logic, only synthetic members Kover counts as uncovered. Listed by exact
// name, so the `*Entity` persistence classes stay measured; the shared patterns are in the root `subprojects` block.
kover {
    reports {
        filters {
            excludes {
                classes(
                    "de.norm.events.artist.Artist",
                    "de.norm.events.genretag.GenreTag",
                    "de.norm.events.promoter.Promoter",
                    "de.norm.events.venue.Venue"
                )
            }
        }
    }
}
