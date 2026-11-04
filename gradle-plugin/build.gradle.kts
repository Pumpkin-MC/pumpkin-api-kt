import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
    alias(libs.plugins.mavenPublish)
}

group = "org.pumpkinmc"
version = providers.gradleProperty("pumpkinApiVersion").getOrElse("0.1.2")

base {
    archivesName.set("pumpkin-api-kt-gradle-plugin")
}

mavenPublishing {
    coordinates("org.pumpkinmc", "pumpkin-api-kt-gradle-plugin", version.toString())
    pom {
        name.set("Pumpkin Kotlin Gradle Plugin")
        description.set("Gradle plugin that builds Kotlin/Wasm Pumpkin plugins from the published API source snapshot.")
    }
}

repositories {
    gradlePluginPortal()
    mavenCentral()
}

val pluginVersion = provider { version.toString() }

tasks.processResources {
    inputs.property("pumpkinApiVersion", pluginVersion)
    from(rootProject.layout.projectDirectory.file("gradle/tool-versions.properties")) {
        into("io/github/pumpkinmc/gradle")
    }
    doLast {
        destinationDir.resolve("io/github/pumpkinmc/gradle/tool-versions.properties")
            .appendText("\npumpkinApiVersion=${pluginVersion.get()}\n")
    }
}

dependencies {
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.0")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}

gradlePlugin {
    plugins {
        create("pumpkinPlugin") {
            id = "org.pumpkinmc.plugin"
            implementationClass = "io.github.pumpkinmc.gradle.PumpkinPlugin"
            displayName = "Pumpkin Kotlin plugin build"
            description = "Builds Kotlin/Wasm Pumpkin plugins from the published API source snapshot."
        }
    }
}
