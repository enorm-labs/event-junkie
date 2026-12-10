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
    // Shared domain model and utilities from the events-core library module
    implementation(project(":events-core"))
    testImplementation(testFixtures(project(":events-core")))

    // Spring AI, for the Anthropic client behind `app.translation.engine=anthropic` (ADR-026).
    //
    // The model module rather than `spring-ai-starter-model-anthropic`, deliberately. The starter
    // auto-configures a ChatModel from `spring.ai.anthropic.*`, and translation is off in every
    // environment, so a bean built from configuration that is normally absent is a startup failure
    // waiting for the first deployment that forgets it. This builds the model inside the one
    // conditional bean instead, from `app.translation.*`, which is where the rest of the switch lives.
    implementation("org.springframework.ai:spring-ai-anthropic")

    // Spring Modulith – enforces modular application structure and provides
    // event publication registry, observability, and documentation support.
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")

    // Spring Actuator
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // The Prometheus exposition format, per PLATFORM_SETUP.md §7 and ADR-015. Version comes from the
    // Boot BOM — do not pin it in gradle.properties; that file's version block is for BOM *overrides*
    // forced by a CVE, and an ordinary pin there would silently hold this behind future Boot releases.
    //
    // Deliberately a registry, not the OTLP exporter. ADR-015 adopted OpenObserve on trial with a
    // written exit, and the property that makes the exit cheap is that both apps emit vendor-neutral
    // Prometheus-format metrics — so swapping the backend is a Helm release and a datasource, never a
    // re-instrumentation.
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

    // SCRAM authentication for r2dbc-postgresql. Constrained rather than declared, because it
    // is a pure transitive: r2dbc-postgresql pins 3.2 in both 1.1.1 and 1.1.2, so upgrading it
    // does not move scram. Drop this block once r2dbc-postgresql ships 3.3+ itself.
    constraints {
        runtimeOnly("com.ongres.scram:scram-client:${property("scram.version")}") {
            because("3.2 is affected by CVE-2026-53712 (high), fixed in 3.3")
        }
        runtimeOnly("com.ongres.scram:scram-common:${property("scram.version")}") {
            because("3.2 is affected by CVE-2026-53712 (high), fixed in 3.3")
        }
    }

    // Validation – Bean Validation API for request body validation (@Valid, @NotBlank, etc.)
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
    // MDCContext, which is what carries the import run's log context across a suspension point.
    // A bare MDC.put does not: MDC is thread-local, a coroutine changes threads, and the field is
    // then simply absent from the JSON rather than wrong — the silent half of #380.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-slf4j")
    implementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test")

    // crawler-commons – robots.txt parsing for RobotsTxtFilter (ADR-007 best-practice #1).
    // See: https://github.com/crawler-commons/crawler-commons
    implementation("com.github.crawler-commons:crawler-commons:${property("crawler-commons.version")}")

    // Brotli decoder for ContentDecodingFilter: Reactor Netty decodes `br` only with the native brotli4j (#5931).
    implementation("org.brotli:dec:${property("brotli-dec.version")}")

    // AWS SDK v2 S3 – writes cached venue images to Hetzner Object Storage, which is S3-compatible
    // (ADR-019). The async client, because every call here is made from a coroutine on a Netty
    // event loop and the blocking one would park it.
    //
    // `apache-client` is excluded deliberately: the `s3` artifact pulls both HTTP implementations,
    // and shipping the synchronous one means a second HTTP stack in the image that nothing calls.
    // See: https://github.com/aws/aws-sdk-java-v2
    implementation("software.amazon.awssdk:s3:${property("awssdk.version")}") {
        exclude(group = "software.amazon.awssdk", module = "apache-client")
    }
    implementation("software.amazon.awssdk:netty-nio-client:${property("awssdk.version")}")

    // Kotlin Logging – idiomatic Kotlin wrapper around SLF4J
    // See: https://github.com/oshai/kotlin-logging
    implementation("io.github.oshai:kotlin-logging-jvm:${property("kotlin-logging.version")}")

    // Slugify – generates URL-friendly slugs from arbitrary strings, with locale support
    // See: https://github.com/slugify/slugify
    implementation("com.github.slugify:slugify:${property("slugify.version")}")

    // Jsoup – robust HTML parser and CSS-selector-based scraper for importing
    // event data from venue websites. Used for parsing only (HTTP fetching goes
    // through Spring WebClient). See: https://jsoup.org/
    implementation("org.jsoup:jsoup:${property("jsoup.version")}")

    // Dev Tools
    developmentOnly("org.springframework.boot:spring-boot-devtools")
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    // Testing
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // Kotest assertions – expressive matchers for readable test assertions
    // See: https://kotest.io/docs/assertions/assertions.html
    testImplementation("io.kotest:kotest-assertions-core:${property("kotest.version")}")

    // Kotest property testing – generated inputs for pure functions such as slugs and name normalizers.
    // Runs under JUnit 5 through `checkAll`, without the Kotest runner. See: https://kotest.io/docs/proptest/property-based-testing.html
    testImplementation("io.kotest:kotest-property:${property("kotest.version")}")

    // MockK – idiomatic Kotlin mocking library, preferred over Mockito for Kotlin tests
    // See: https://mockk.io/
    testImplementation("io.mockk:mockk:${property("mockk.version")}")

    // MockWebServer – scriptable local HTTP server for exercising the real WebClient
    // request pipeline (URL encoding, headers, status handling) end to end.
    // The `mockwebserver3` artifact is okhttp 5's current API. Deliberately not the legacy
    // `com.squareup.okhttp3:mockwebserver`, which still exists at 5.x only as a deprecation
    // bridge whose MockWebServer extends JUnit 4's ExternalResource — it would drag
    // junit:junit onto the test classpath of a JUnit 5-only project.
    // See: https://github.com/square/okhttp/tree/master/mockwebserver
    testImplementation("com.squareup.okhttp3:mockwebserver3:${property("mockwebserver.version")}")

    // Testcontainers
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-r2dbc")
    // MinIO, so ImageStorage is exercised against a real S3 API rather than a mock. ADR-019 §2.9
    // rejects a filesystem adapter for the same reason: key encoding, content type and streaming
    // faults would then appear only after a deploy.
    testImplementation("org.testcontainers:testcontainers-minio")
    // A TCP proxy between the importer and PostgreSQL, so a test can reset every pooled connection (#3383).
    testImplementation("org.testcontainers:testcontainers-toxiproxy")
}

kotlin {
    compilerOptions {
        // `-Xemit-jvm-type-annotations` writes `List<@Valid EventArtistRequest>` into the bytecode;
        // without it Hibernate Validator never sees the element's `@Valid` and skips the cascade (#3317).
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xemit-jvm-type-annotations")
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
