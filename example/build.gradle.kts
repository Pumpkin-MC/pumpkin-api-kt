import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    kotlin("multiplatform") version "2.5.0"
    id("org.pumpkinmc.plugin") version "0.2.1"
}

repositories {
    val ciRepository = providers.environmentVariable("PUMPKIN_CI_REPOSITORY").orNull
    if (ciRepository != null) {
        maven { url = uri(ciRepository) }
    } else {
        mavenLocal()
    }
    mavenCentral()
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmWasi {
        wasmtime()
        binaries.executable()
    }
}

pumpkin {
    apiVersion.set("0.2.1")
    pluginClass.set("example.ExamplePlugin")
}
