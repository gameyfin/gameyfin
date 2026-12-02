rootProject.name = "Gameyfin"

pluginManagement {
    repositories {
        gradlePluginPortal()
        maven(url = "https://maven.vaadin.com/vaadin-prereleases")
    }
}

include(":plugin-api")
include(":app")

// Standalone plugin checkouts participate only in an explicit development composite.
providers.gradleProperty("pluginDevDir").orNull?.let { directory ->
    val root = file(directory)
    require(root.isDirectory) { "pluginDevDir must be a directory: $root" }
    // Register this build's API for substitution in every included plugin build.
    includeBuild(".") {
        dependencySubstitution {
            substitute(module("org.gameyfin:plugin-api")).using(project(":plugin-api"))
        }
    }
    root.listFiles().orEmpty()
        .filter { it.isDirectory && it.resolve("settings.gradle.kts").isFile }
        .sortedBy { it.name }
        .forEach { includeBuild(it) }
}
