pluginManagement {
    val pluginVersion = providers.gradleProperty("pumpkinPluginVersion").getOrElse("0.2.1")
    plugins {
        id("org.pumpkinmc.plugin") version pluginVersion
    }
    repositories {
        val developmentRepository = providers.environmentVariable("PUMPKIN_CI_REPOSITORY").orNull
        if (developmentRepository != null) maven { url = uri(developmentRepository) }
        else mavenLocal()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "pumpkin-kotlin-tests"

// The JVM helper suites can run before the SDK and its Gradle plugin have been published.
val withComponents = providers.environmentVariable("PUMPKIN_CI_REPOSITORY").isPresent ||
    providers.gradleProperty("pumpkinServerExecutable").isPresent ||
    providers.environmentVariable("PUMPKIN_SERVER_EXECUTABLE").isPresent ||
    providers.gradleProperty("withWasmTests").isPresent
if (withComponents) include(":component", ":component-peer")
