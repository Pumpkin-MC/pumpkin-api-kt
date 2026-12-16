import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    kotlin("multiplatform")
    id("org.pumpkinmc.plugin")
}

repositories {
    val developmentRepository = providers.environmentVariable("PUMPKIN_CI_REPOSITORY").orNull
    if (developmentRepository != null) maven { url = uri(developmentRepository) }
    else mavenLocal()
    mavenCentral()
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmWasi {
        // Keep the compiler output name aligned with the consumer component task.
        (this as org.jetbrains.kotlin.gradle.targets.js.dsl.KotlinJsTargetDsl).outputModuleName.set(project.name)
        nodejs()
        binaries.executable()
    }
}

pumpkin {
    apiVersion.set(providers.gradleProperty("pumpkinApiVersion").getOrElse("0.2.1"))
    pluginClass.set("integration.ApiTestPlugin")
}

// The fixture is exercised by the root Wasm host suite, not Kotlin's Node runner.
tasks.named("check") { setDependsOn(listOf("validatePluginRelease")) }
