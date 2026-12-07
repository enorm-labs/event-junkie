plugins {
    kotlin("jvm")
    kotlin("plugin.spring")
    id("org.springframework.boot")
    id("io.spring.dependency-management")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(property("java.version").toString().toInt())
    }
}

repositories {
    mavenCentral()
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.ai:spring-ai-bom:${property("spring-ai.version")}")
        mavenBom("org.springframework.modulith:spring-modulith-bom:${property("spring-modulith.version")}")
    }
}

dependencies {
    implementation(project(":events-core"))
    testImplementation(testFixtures(project(":events-core")))

    // The Anthropic model module behind `app.translation.engine=anthropic` (ADR-026), not the starter. The starter
    // builds a ChatModel from `spring.ai.anthropic.*`, which is absent where translation is off: a startup failure.
    implementation("org.springframework.ai:spring-ai-anthropic")

    implementation("org.springframework.modulith:spring-modulith-starter-core")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")

    // Spring Actuator
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // The Prometheus format (ADR-015), versioned by the Boot BOM. A pin in gradle.properties would silently hold it back.
    // A registry, not the OTLP exporter, so swapping the metrics backend stays a Helm release, never a re-instrumentation.
    implementation("io.micrometer:micrometer-registry-prometheus")
    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")

    // Database
    implementation("org.springframework.boot:spring-boot-starter-data-r2dbc")
    testImplementation("org.springframework.boot:spring-boot-starter-data-r2dbc-test")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework:spring-jdbc")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.postgresql:r2dbc-postgresql")

    // SCRAM for r2dbc-postgresql, constrained because it is a pure transitive: r2dbc-postgresql pins 3.2.
    // Drop this block once r2dbc-postgresql ships 3.3+ itself.
    constraints {
        runtimeOnly("com.ongres.scram:scram-client:${property("scram.version")}") {
            because("3.2 is affected by CVE-2026-53712 (high), fixed in 3.3")
        }
        runtimeOnly("com.ongres.scram:scram-common:${property("scram.version")}") {
            because("3.2 is affected by CVE-2026-53712 (high), fixed in 3.3")
        }
    }

    implementation("org.springframework.boot:spring-boot-starter-validation")

    // Web
    implementation("org.springframework.boot:spring-boot-starter-webclient")
    testImplementation("org.springframework.boot:spring-boot-starter-webclient-test")
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    testImplementation("org.springframework.boot:spring-boot-starter-webflux-test")

    // SpringDoc OpenAPI – the spec generation ships; Swagger UI is for `bootRun` and the tests only,
    // so its webjar stays out of the jar and the OWASP scan. See: https://springdoc.org/#getting-started
    implementation("org.springdoc:springdoc-openapi-starter-webflux-api:${property("springdoc.version")}")
    testAndDevelopmentOnly("org.springdoc:springdoc-openapi-starter-webflux-ui:${property("springdoc.version")}")

    // Kotlin
    implementation("io.projectreactor.kotlin:reactor-kotlin-extensions")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactor")
    // MDCContext carries the import run's log context across a suspension point. MDC is thread-local,
    // and a coroutine changes threads, so without it the field is silently absent (#380).
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-slf4j")
    implementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test")

    // robots.txt parsing for RobotsTxtFilter (ADR-007).
    implementation("com.github.crawler-commons:crawler-commons:${property("crawler-commons.version")}")

    // Brotli decoder for ContentDecodingFilter: Reactor Netty decodes `br` only with the native brotli4j (#5931).
    implementation("org.brotli:dec:${property("brotli-dec.version")}")

    // Cached venue images in S3-compatible object storage (ADR-019). The async client, because every call runs in a
    // coroutine on a Netty event loop. `apache-client` excluded: nothing calls a second, synchronous HTTP stack.
    implementation("software.amazon.awssdk:s3:${property("awssdk.version")}") {
        exclude(group = "software.amazon.awssdk", module = "apache-client")
    }
    implementation("software.amazon.awssdk:netty-nio-client:${property("awssdk.version")}")

    implementation("io.github.oshai:kotlin-logging-jvm:${property("kotlin-logging.version")}")

    implementation("com.github.slugify:slugify:${property("slugify.version")}")

    // Parsing only: the throttled WebClient does the fetching.
    implementation("org.jsoup:jsoup:${property("jsoup.version")}")

    // Dev Tools
    developmentOnly("org.springframework.boot:spring-boot-devtools")
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    // Testing
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    testImplementation("io.kotest:kotest-assertions-core:${property("kotest.version")}")

    // Property tests run under JUnit 5 through `checkAll`, without the Kotest runner.
    testImplementation("io.kotest:kotest-property:${property("kotest.version")}")

    testImplementation("io.mockk:mockk:${property("mockk.version")}")

    // `mockwebserver3`, not the legacy `mockwebserver`, whose JUnit 4 base class would put junit:junit on the classpath.
    testImplementation("com.squareup.okhttp3:mockwebserver3:${property("mockwebserver.version")}")

    // Testcontainers
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-r2dbc")
    // MinIO, a real S3 API: key encoding, content type and streaming faults would otherwise show only after a deploy.
    testImplementation("org.testcontainers:testcontainers-minio")
    // A TCP proxy between the importer and PostgreSQL, so a test can reset every pooled connection (#3383).
    testImplementation("org.testcontainers:testcontainers-toxiproxy")
}

kotlin {
    compilerOptions {
        // `-Xemit-jvm-type-annotations` writes `List<@Valid EventArtistRequest>` into the bytecode;
        // without it Hibernate Validator never sees the element's `@Valid` and skips the cascade (#3317).
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xemit-jvm-type-annotations", "-Xstrict-equality-for-structural-classes")
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}

// Two test JVMs: this suite is the backend's critical path, and each Testcontainers test owns its database.
// The CI runner has four vCPUs; `updateSchemaDump` runs one class, so a second fork there starts nothing.
// `-PimporterTestForks=1` trades that speed for up to 3g of memory: agent-refactor.yml sets it (#6188).
val importerTestForks = providers.gradleProperty("importerTestForks").map(String::toInt).getOrElse(2)

tasks.test {
    maxParallelForks = importerTestForks
    // `OpenApiDocumentTest` writes it and `scripts/api-schema-parity.sh importer` reads it (#5730). An
    // output, so a build-cache hit restores the file instead of skipping the test that writes it.
    val openApiDocument = layout.buildDirectory.file("openapi/api-docs.json")
    systemProperty("openapi.document", openApiDocument.get().asFile.absolutePath)
    outputs.file(openApiDocument).withPropertyName("openapi.document")
}

// The scraper tests once more under jsoup's web query mode, the default from jsoup 1.25.1, where a
// query matches descendants only and `~=` matches a token, not a regex. A selector that leans on
// the legacy mode fails here before the bump does it on the cluster (#4871). Delete this task once
// jsoup's legacy mode is gone (1.26.1).
val webQueryModeTest =
    tasks.register<Test>("webQueryModeTest") {
        group = "verification"
        description = "Run the scraper tests under jsoup's web query mode."
        testClassesDirs =
            sourceSets.test
                .get()
                .output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        filter {
            includeTestsMatching("de.norm.events.scraper.*")
            // Wall-clock timeouts and no jsoup: a CPU-heavy class in the other fork starved its 300 ms timer (#4897). `test` runs it.
            excludeTestsMatching("de.norm.events.scraper.HostResponseTimeoutTest")
        }
        systemProperty("jsoup.queryMode", "web")
        maxParallelForks = importerTestForks
        mustRunAfter(tasks.test)
    }

tasks.check { dependsOn(webQueryModeTest) }

// The one command that rewrites docs/architecture/schema.sql. It is the same test, told to write
// instead of fail, so the output cannot disagree with what the build then asserts.
tasks.register<Test>("updateSchemaDump") {
    group = "documentation"
    description = "Regenerate docs/architecture/schema.sql from a freshly migrated database."

    testClassesDirs =
        sourceSets.test
            .get()
            .output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter { includeTestsMatching("de.norm.events.docs.SchemaDumpTest") }
    systemProperty("updateSchemaDump", "true")

    // It writes a file Gradle does not know it writes, so a second run must not be skipped.
    outputs.upToDateWhen { false }
}
