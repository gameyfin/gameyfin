import org.apache.tools.ant.filters.ReplaceTokens
import java.util.*

group = "org.gameyfin"
version = rootProject.version
val appMainClass = "org.gameyfin.app.GameyfinApplicationKt"

plugins {
    id("org.springframework.boot")
    id("io.spring.dependency-management")
    id("com.vaadin")
    kotlin("jvm")
    kotlin("plugin.spring")
    kotlin("plugin.jpa")
    id("com.google.devtools.ksp")
    application
    jacoco
    id("org.sonarqube")
    kotlin("kapt")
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
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:${rootProject.extra["springDocVersion"]}")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-aspectj")
    implementation("org.springframework.boot:spring-boot-starter-jackson")
    implementation("org.springframework.cloud:spring-cloud-starter")
    implementation("jakarta.validation:jakarta.validation-api:${rootProject.extra["jakartaValidationVersion"]}")

    // Kotlin extensions
    implementation(kotlin("reflect"))

    // Reactive
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    implementation("io.projectreactor.kotlin:reactor-kotlin-extensions")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactor")

    // Vaadin Hilla
    implementation("com.vaadin:vaadin-core") {
        exclude("com.vaadin:flow-react")
    }
    implementation("com.vaadin:vaadin-spring-boot-starter")
    implementation("com.vaadin:hilla-spring-boot-starter")

    // Logging
    implementation("io.github.oshai:kotlin-logging-jvm:${rootProject.extra["kotlinLoggingVersion"]}")

    // Persistence & I/O
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-liquibase")
    implementation("commons-io:commons-io:${rootProject.extra["commonsIoVersion"]}")
    implementation("com.google.guava:guava:${rootProject.extra["guavaVersion"]}")

    // SSO
    implementation("org.springframework.boot:spring-boot-starter-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("org.springframework.security:spring-security-oauth2-jose")

    // Notifications
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("ch.digitalfondue.mjml4j:mjml4j:${rootProject.extra["mjml4jVersion"]}")

    // Plugins
    implementation(project(":plugin-api"))
    implementation("org.pf4j:pf4j-update:${rootProject.extra["pf4jUpdateVersion"]}") {
        // The PF4J version is provided by the plugin-api
        exclude(group = "org.pf4j", module = "pf4j")
    }

    // Caching
    implementation("com.github.ben-manes.caffeine:caffeine:${rootProject.extra["caffeineVersion"]}")

    // Utils
    implementation("org.apache.tika:tika-core:${rootProject.extra["tikaVersion"]}")
    implementation("org.apache.tika:tika-parser-image-module:${rootProject.extra["tikaVersion"]}")
    implementation("me.xdrop:fuzzywuzzy:${rootProject.extra["fuzzywuzzyVersion"]}")
    implementation("com.vanniktech:blurhash:${rootProject.extra["blurhashVersion"]}")

    // Development
    developmentOnly("org.springframework.boot:spring-boot-devtools")
    developmentOnly("com.vaadin:vaadin-dev")
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")
    kapt("org.springframework.boot:spring-boot-configuration-processor")
    runtimeOnly(libs.com.h2database.h2)
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    // Testing
    testImplementation(kotlin("test"))
    testImplementation("org.springframework.boot:spring-boot-starter-test") {
        exclude(group = "org.mockito", module = "mockito-core")
    }
    testImplementation("io.mockk:mockk:${rootProject.extra["mockkVersion"]}")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("io.projectreactor:reactor-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter:${rootProject.extra["testContainersVersion"]}")
    testImplementation("org.testcontainers:postgresql:${rootProject.extra["testContainersVersion"]}")
}

dependencyManagement {
    imports {
        mavenBom("com.vaadin:vaadin-bom:${rootProject.extra["vaadinVersion"]}")
        mavenBom("org.springframework.cloud:spring-cloud-dependencies:${rootProject.extra["springCloudVersion"]}")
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
