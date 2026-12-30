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

// `springBoot { buildInfo }`, which stamps the version and commit `GET /meta` serves, is
// configured once for every Boot application in the root build (docs/LEGAL.md §4.3).

repositories {
    mavenCentral()
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.modulith:spring-modulith-bom:${property("spring-modulith.version")}")
    }
}

dependencies {
    implementation(project(":events-core"))

    // The fixtures carry `ModuleDiagram`, which ModularityTests uses here and in the importer. Each
    // module can only see its own application class, so the generator is shared rather than copied.
    testImplementation(testFixtures(project(":events-core")))

    // Spring Modulith
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")

    // Spring Actuator
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // The Prometheus exposition format (PLATFORM_SETUP.md §7, ADR-015); version from the Boot BOM,
    // never pinned in gradle.properties, whose version block is for CVE-forced overrides. A
    // registry, not the OTLP exporter: ADR-015 adopted OpenObserve on trial, and swapping the backend
    // stays a Helm release rather than a re-instrumentation.
    implementation("io.micrometer:micrometer-registry-prometheus")
    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")

    // Database
    implementation("org.springframework.boot:spring-boot-starter-data-r2dbc")
    testImplementation("org.springframework.boot:spring-boot-starter-data-r2dbc-test")
    implementation("org.springframework:spring-jdbc")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.postgresql:r2dbc-postgresql")

    // SCRAM for r2dbc-postgresql, constrained because it is a pure transitive: r2dbc-postgresql pins
    // 3.2. Drop once r2dbc-postgresql ships 3.3+ itself.
    constraints {
        runtimeOnly("com.ongres.scram:scram-client:${property("scram.version")}") {
            because("3.2 is affected by CVE-2026-53712 (high), fixed in 3.3")
        }
        runtimeOnly("com.ongres.scram:scram-common:${property("scram.version")}") {
            because("3.2 is affected by CVE-2026-53712 (high), fixed in 3.3")
        }
    }

    // Web
    implementation("org.springframework.boot:spring-boot-starter-webclient")
    testImplementation("org.springframework.boot:spring-boot-starter-webclient-test")
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    testImplementation("org.springframework.boot:spring-boot-starter-webflux-test")

    // SpringDoc OpenAPI – the spec generation ships; Swagger UI is for `bootRun` and the tests only,
    // so its webjar stays out of the jar and the OWASP scan. See: https://springdoc.org/#getting-started
    implementation("org.springdoc:springdoc-openapi-starter-webflux-api:${property("springdoc.version")}")
    testAndDevelopmentOnly("org.springdoc:springdoc-openapi-starter-webflux-ui:${property("springdoc.version")}")

    // Object storage for the cached venue images (ADR-019). `apache-client` excluded as in the
    // importer: the async client uses Netty, and the unused implementation still takes findings.
    implementation("software.amazon.awssdk:s3:${property("awssdk.version")}") {
        exclude(group = "software.amazon.awssdk", module = "apache-client")
    }
    implementation("software.amazon.awssdk:netty-nio-client:${property("awssdk.version")}")

    // The read-through cache in front of that bucket (#847), version-managed by Boot's BOM. Hetzner
    // Object Storage is Ceph on spinning disks, so a miss is a seek per image per first visitor.
    implementation("com.github.ben-manes.caffeine:caffeine")

    implementation("io.github.oshai:kotlin-logging-jvm:${property("kotlin-logging.version")}")

    // Visitor sign-in: sessions, CSRF and /api/me (ADR-053)
    implementation("org.springframework.boot:spring-boot-starter-security")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    // Passkeys (#3888): Spring Security has no reactive WebAuthn yet (ADR-053 rule 7). The test module brings a software authenticator.
    implementation("com.webauthn4j:webauthn4j-core:${property("webauthn4j.version")}")
    testImplementation("com.webauthn4j:webauthn4j-test:${property("webauthn4j.version")}")

    // Transactional mail through Scaleway TEM over SMTP (ADR-054)
    implementation("org.springframework.boot:spring-boot-starter-mail")
    testImplementation("com.icegreen:greenmail-junit5:${property("greenmail.version")}")

    // Web Push (ADR-055): a local push service for the sender's flow test, as the importer uses it for its WebClient.
    testImplementation("com.squareup.okhttp3:mockwebserver3:${property("mockwebserver.version")}")

    // Kotlin
    implementation("io.projectreactor.kotlin:reactor-kotlin-extensions")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactor")
    // Micrometer's ContextRegistry, how a request's log context survives the reactive chain (#380).
    // Transitive at runtime through Reactor, but LogContextConfiguration names the type, so declared.
    implementation("io.micrometer:context-propagation")
    implementation("tools.jackson.module:jackson-module-kotlin")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test")

    // Dev Tools
    developmentOnly("org.springframework.boot:spring-boot-devtools")
    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    // Testing
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    testImplementation("io.kotest:kotest-assertions-core:${property("kotest.version")}")

    // Property tests for the calendar feed and the notification cursor, under JUnit 5 through `checkAll`.
    testImplementation("io.kotest:kotest-property:${property("kotest.version")}")

    // Testcontainers
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-r2dbc")
    // A real S3 API for the serving tests: what has to hold is that a key written by the importer
    // reads back through this client's configuration.
    testImplementation("org.testcontainers:testcontainers-minio")
    // A TCP proxy between the BFF and PostgreSQL, so a test can reset every pooled connection (#2318).
    testImplementation("org.testcontainers:testcontainers-toxiproxy")

    // Flyway (test only): the BFF owns no migrations, so integration tests run the importer's
    // against the real schema with zero DDL duplication.
    testImplementation("org.springframework.boot:spring-boot-starter-flyway")
    testImplementation("org.flywaydb:flyway-database-postgresql")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xstrict-equality-for-structural-classes")
    }
}

// The importer owns the migrations (ADR-005), and this BFF reads the columns they create, so the
// build records the highest version it was compiled against. `SchemaVersionHealthIndicator` keeps
// readiness DOWN until the database has reached it (#3384).
val migrationDirectory = rootProject.layout.projectDirectory.dir("events-importer/src/main/resources/db/migration")
val generateExpectedSchemaVersion =
    tasks.register("generateExpectedSchemaVersion") {
        val migrations = migrationDirectory
        val output = layout.buildDirectory.dir("generated/schema-version")
        inputs.dir(migrations).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("migrations")
        outputs.dir(output).withPropertyName("output")
        doLast {
            val highest =
                migrations.asFile
                    .listFiles()
                    .orEmpty()
                    .mapNotNull {
                        Regex("""^V(\d+)__""")
                            .find(it.name)
                            ?.groupValues
                            ?.get(1)
                            ?.toInt()
                    }.maxOrNull() ?: error("No V<n>__ migration in ${migrations.asFile}")
            output.get().file("META-INF/expected-schema-version").asFile.apply {
                parentFile.mkdirs()
                writeText("$highest\n")
            }
        }
    }
sourceSets.main {
    resources.srcDir(generateExpectedSchemaVersion)
}

tasks.withType<Test> {
    useJUnitPlatform()
    // An absolute filesystem path, independent of the test working directory.
    systemProperty(
        "spring.flyway.locations",
        "filesystem:${migrationDirectory.asFile}"
    )
    // The shared dataset (#272), read by FixtureTest through the same door as the migrations above.
    val fixture = rootProject.file("fixtures/events.sql")
    systemProperty("fixture.sql", fixture.absolutePath)
    // **Declared as an input, or editing the fixture leaves the task UP-TO-DATE** and the last run's
    // verdict is reported for a file that has changed. A system property is not an input by itself.
    inputs.file(fixture).withPropertyName("fixture.sql").withPathSensitivity(PathSensitivity.RELATIVE)
    // The two signed-in accounts on top of it (#4102), and the tokens the clients read; AccountFixtureTest holds both.
    listOf("fixture.accounts.sql" to "fixtures/accounts.sql", "fixture.accounts.json" to "fixtures/accounts.json").forEach { (name, path) ->
        val file = rootProject.file(path)
        systemProperty(name, file.absolutePath)
        inputs.file(file).withPropertyName(name).withPathSensitivity(PathSensitivity.RELATIVE)
    }
    // `OpenApiDocumentTest` writes it and `scripts/api-schema-parity.sh` reads it (#370). An output,
    // so a build-cache hit restores the file instead of skipping the test that writes it.
    val openApiDocument = layout.buildDirectory.file("openapi/api-docs.json")
    systemProperty("openapi.document", openApiDocument.get().asFile.absolutePath)
    outputs.file(openApiDocument).withPropertyName("openapi.document")
}

// The sitemap suite again, under production's direct-memory cap (`bff.maxDirectMemorySize` in the chart), so a sitemap
// that outgrows it fails here first (#7693). Not the whole suite: its cached contexts each hold a Netty server and a
// connection pool, and production runs one of each.
val testUnderDirectMemoryCap by tasks.registering(Test::class) {
    val testSourceSet = sourceSets.test.get()
    description = "Runs SitemapControllerTest with -XX:MaxDirectMemorySize=64m, as the BFF runs in production."
    group = "verification"
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    filter { includeTestsMatching("de.norm.events.sitemap.SitemapControllerTest") }
    jvmArgs("-XX:MaxDirectMemorySize=64m")
}
tasks.check { dependsOn(testUnderDirectMemoryCap) }
