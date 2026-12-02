import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import java.nio.file.Files

group = "org.gameyfin"
version = "2.8.2-preview"

allprojects {
    dependencyLocking {
        lockAllConfigurations()
    }

    repositories {
        mavenCentral()
        mavenLocal()
        maven {
            setUrl("https://maven.vaadin.com/vaadin-prereleases/")
        }
    }
}

plugins {
    alias(libs.plugins.kotlin.jvm)
    // Register the kapt version before the app applies it from the Kotlin plugin classpath.
    alias(libs.plugins.kotlin.kapt) apply false
}

tasks.named<Jar>("jar") {
    enabled = false
}

subprojects {
    apply(plugin = "java")

    java.sourceCompatibility = JavaVersion.VERSION_25
    java.targetCompatibility = JavaVersion.VERSION_25

    tasks.withType<KotlinJvmCompile> {
        compilerOptions {
            languageVersion = KotlinVersion.KOTLIN_2_4
            apiVersion = KotlinVersion.KOTLIN_2_4
            jvmTarget = JvmTarget.JVM_25
            progressiveMode = true
            freeCompilerArgs.add("-Xjsr305=strict")
        }
    }
}

tasks.named("dependencies") {
    if (gradle.startParameter.isWriteDependencyLocks) {
        dependsOn(subprojects.map { "${it.path}:dependencies" })
    }
}

val buildDevPlugins = tasks.register("buildDevPlugins") {
    group = "build"
    description = "Prepares opted-in standalone plugin checkouts for PF4J source debugging"
    dependsOn(gradle.includedBuilds.filter { it.projectDir != rootDir }.map { it.task(":prepareDevPlugin") })
}

abstract class UpdatePackageJsonVersionTask : DefaultTask() {
    @get:Input
    abstract val projectVersion: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packageJsonFile: RegularFileProperty

    @TaskAction
    @Suppress("UNCHECKED_CAST")
    fun updateVersion() {
        val packageJson = packageJsonFile.get().asFile
        val parsedJson = JsonSlurper().parse(packageJson) as MutableMap<String, Any>

        // Update the version field with the Gradle project version
        parsedJson["version"] = projectVersion.get()

        // Convert the updated map back to a JSON string
        var stringifiedJson = JsonOutput.toJson(parsedJson)
        stringifiedJson = JsonOutput.prettyPrint(stringifiedJson)

        // Re-adjust indentation to 2 spaces (npm default)
        stringifiedJson = stringifiedJson.replace(Regex("^((?: {4})+)", RegexOption.MULTILINE)) {
            "  ".repeat(it.value.length / 4)
        }

        // Write the updated JSON back to package.json
        Files.write(packageJson.toPath(), stringifiedJson.toByteArray())
    }
}

val updatePackageJsonVersion = tasks.register<UpdatePackageJsonVersionTask>("updatePackageJsonVersion") {
    group = "build"
    description = "Syncs package.json version with Gradle project version"
    projectVersion.set(version.toString())
    packageJsonFile.set(file("app/package.json"))
}

tasks.named("build") {
    dependsOn(updatePackageJsonVersion)
    if (providers.gradleProperty("pluginDevDir").isPresent) {
        dependsOn(buildDevPlugins)
    }
}
