import org.apache.tools.ant.filters.ReplaceTokens
import java.util.*

group = "org.gameyfin"
version = rootProject.version
val appMainClass = "org.gameyfin.app.GameyfinApplicationKt"

plugins {
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.vaadin)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.kotlin.jpa)
    alias(libs.plugins.ksp)
    application
    jacoco
    alias(libs.plugins.sonarqube)
    alias(libs.plugins.kotlin.kapt)
}

application {
    mainClass.set(appMainClass)
}

springBoot {
    buildInfo {
        properties {
            additional.set(mapOf("git.commit" to providers.environmentVariable("GITHUB_SHA").getOrElse("unknown")))
        }
    }
}

allOpen {
    annotations("javax.persistence.Entity", "javax.persistence.MappedSuperclass", "javax.persistence.Embedabble")
}

repositories {
    maven {
        setUrl("https://maven.vaadin.com/vaadin-addons")
    }
    mavenCentral()
}

dependencies {
    // Spring Boot
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.security)
    implementation(libs.springdoc.openapi.starter.webmvc.ui)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.aspectj)
    implementation(libs.spring.boot.starter.jackson)
    implementation(libs.spring.cloud.starter)
    implementation(libs.jakarta.validation.api)

    // Kotlin extensions
    implementation(libs.kotlin.reflect)

    // Reactive
    implementation(libs.spring.boot.starter.webflux)
    implementation(libs.reactor.kotlin.extensions)
    implementation(libs.kotlinx.coroutines.reactor)

    // Vaadin Hilla
    implementation(libs.vaadin.core) {
        exclude("com.vaadin:flow-react")
    }
    implementation(libs.vaadin.spring.boot.starter)
    implementation(libs.vaadin.hilla.spring.boot.starter)

    // Logging
    implementation(libs.kotlin.logging)

    // Persistence & I/O
    implementation(libs.spring.boot.starter.data.jpa)
    implementation(libs.spring.boot.starter.liquibase)
    implementation(libs.commons.io)
    implementation(libs.guava)

    // SSO
    implementation(libs.spring.boot.starter.oauth2.client)
    implementation(libs.spring.boot.starter.oauth2.resource.server)
    implementation(libs.spring.security.oauth2.jose)

    // Notifications
    implementation(libs.spring.boot.starter.mail)
    implementation(libs.mjml4j)

    // Plugins
    implementation(project(":plugin-api"))
    implementation(libs.pf4j.update) {
        // The PF4J version is provided by the plugin-api
        exclude(group = "org.pf4j", module = "pf4j")
    }

    // Caching
    implementation(libs.caffeine)

    // Utils
    implementation(libs.tika.core)
    implementation(libs.tika.parser.image.module)
    implementation(libs.fuzzywuzzy)
    implementation(libs.blurhash)

    // Development
    developmentOnly(libs.spring.boot.devtools)
    developmentOnly(libs.vaadin.dev)
    annotationProcessor(libs.spring.boot.configuration.processor)
    kapt(libs.spring.boot.configuration.processor)
    runtimeOnly(libs.h2database)
    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.micrometer.registry.prometheus)

    // Testing
    testImplementation(libs.kotlin.test)
    testImplementation(libs.spring.boot.starter.test) {
        exclude(group = "org.mockito", module = "mockito-core")
    }
    testImplementation(libs.mockk)
    testImplementation(libs.spring.security.test)
    testImplementation(libs.reactor.test)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.testcontainers.postgresql)
}

dependencyManagement {
    imports {
        mavenBom(libs.vaadin.bom.get().let { "${it.group}:${it.name}:${it.version}" })
        mavenBom(libs.spring.cloud.bom.get().let { "${it.group}:${it.name}:${it.version}" })
    }
}

tasks.withType<Test> {
    inputs.property("testPostgres", providers.environmentVariable("GAMEYFIN_TEST_POSTGRES").orElse("false"))
    useJUnitPlatform()
    // Separate JVMs isolate MockK static/object mocks and other process-wide state.
    // Keep JUnit execution sequential inside each worker. Cap the default to avoid
    // competing with compilation and container-based tests for CI runner memory.
    maxParallelForks = providers.gradleProperty("testForks").map {
        require(it.toIntOrNull()?.let { forks -> forks > 0 } == true) {
            "testForks must be a positive integer"
        }
        it.toInt()
    }.getOrElse(Runtime.getRuntime().availableProcessors().coerceAtMost(4))
    // Isolated integration databases always use a disposable test key, never a deployment secret.
    environment("APP_KEY", Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() }))
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required = true
        xml.outputLocation = layout.buildDirectory.file("reports/jacoco/test/jacocoTestReport.xml")
    }
}

tasks.named("sonar") {
    dependsOn(tasks.jacocoTestReport)
}

sonar {
    properties {
        property("sonar.organization", "gameyfin")
        property("sonar.projectKey", "gameyfin_gameyfin")
        property("sonar.projectName", "gameyfin")
        property("sonar.host.url", "https://sonarcloud.io")
        property("sonar.coverage.jacoco.xmlReportPaths", "build/reports/jacoco/test/jacocoTestReport.xml")
        property("sonar.coverage.exclusions", "**/*Config.kt,**/org/gameyfin/db/h2/**")
    }
}

tasks.named<ProcessResources>("processResources") {
    val projectVersion = rootProject.version.toString()
    filesMatching("application.yml") {
        filter<ReplaceTokens>("tokens" to mapOf("project.version" to projectVersion))
    }
}


// Production builds never discover or build plugin sources.
providers.gradleProperty("pluginDevDir").orNull?.let { directory ->
    tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
        dependsOn(rootProject.tasks.named("buildDevPlugins"))
        systemProperty("pf4j.mode", "development")
        systemProperty("pf4j.pluginsDir", rootProject.file(directory).absolutePath)
    }
}
