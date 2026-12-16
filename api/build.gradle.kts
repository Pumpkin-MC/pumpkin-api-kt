import org.gradle.jvm.tasks.Jar
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import java.util.Properties
import java.util.concurrent.TimeUnit

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.mavenPublish)
}

group = "org.pumpkinmc"
version = providers.gradleProperty("pumpkinApiVersion").getOrElse("0.1.2")

base {
    archivesName.set("pumpkin-api-kt")
}

repositories {
    mavenCentral()
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmWasi {
        nodejs()
    }
}

mavenPublishing {
    coordinates("org.pumpkinmc", "pumpkin-api-kt", version.toString())
    pom {
        name.set("Pumpkin Plugin API for Kotlin")
        description.set("Kotlin/Wasm (WASI) plugin API bindings for the Pumpkin Minecraft server.")
    }
}

val cargoHome = providers.environmentVariable("CARGO_HOME")
    .orElse(providers.systemProperty("user.home").map { "$it/.cargo" })
val executableSuffix = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) ".exe" else ""
val cargoExecutable = cargoHome.map { "$it/bin/cargo$executableSuffix" }

val witDirectory = rootProject.layout.projectDirectory.dir("wit/v0.1")
val toolVersions = Properties().apply {
    load(providers.fileContents(rootProject.layout.projectDirectory.file("gradle/tool-versions.properties")).asText.get().reader())
}
val witBindgenRepository = toolVersions.getProperty("witBindgenRepository")
val witBindgenRevision = toolVersions.getProperty("witBindgenRevision")
val witBindgenDirectory = layout.projectDirectory.dir("tools/wit-bindgen/$witBindgenRevision")
val witBindgen = witBindgenDirectory.file("bin/wit-bindgen$executableSuffix")
val generatedBindings = layout.buildDirectory.dir("generated/wit/wasmWasiMain/kotlin")

val installWitBindgen by tasks.registering(Exec::class) {
    group = "build setup"
    description = "Installs Pumpkin's pinned Kotlin binding generator."

    inputs.property("repository", witBindgenRepository)
    inputs.property("revision", witBindgenRevision)
    outputs.dir(witBindgenDirectory)

    onlyIf("the pinned binding generator is not already installed") {
        val manifest = witBindgenDirectory.file(".crates.toml").asFile
        val matchesRevision = manifest.isFile &&
            manifest.readText().contains("git+$witBindgenRepository?rev=$witBindgenRevision#$witBindgenRevision)")
        val usable = matchesRevision && witBindgen.asFile.isFile && runCatching {
            val process = ProcessBuilder(witBindgen.asFile.absolutePath, "--version")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            try {
                process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        }.getOrDefault(false)
        !usable
    }

    commandLine(
        cargoExecutable.get(),
        "install",
        "wit-bindgen-cli",
        "--force",
        "--git", witBindgenRepository,
        "--rev", witBindgenRevision,
        "--locked",
        "--root", witBindgenDirectory.asFile.absolutePath,
    )
}

val generateWitBindings by tasks.registering(Exec::class) {
    group = "build"
    description = "Generates Kotlin bindings for the published Pumpkin API."

    dependsOn(installWitBindgen)
    inputs.dir(witDirectory)
    inputs.file(witBindgen)
    inputs.property("kotlinPackage", "org.pumpkinmc.api")
    inputs.property("kotlinImports", "org.pumpkinmc.plugin.*")
    outputs.dir(generatedBindings)

    doFirst {
        val outputDirectory = generatedBindings.get().asFile
        check(outputDirectory.deleteRecursively() || !outputDirectory.exists()) {
            "Could not remove stale bindings from $outputDirectory"
        }
        check(outputDirectory.mkdirs() || outputDirectory.isDirectory) {
            "Could not create bindings directory $outputDirectory"
        }
    }

    commandLine(
        witBindgen.asFile.absolutePath,
        "kotlin",
        "--kotlin-imports", "org.pumpkinmc.plugin.*",
        "--kotlin-package-name", "org.pumpkinmc.api",
        witDirectory.asFile.absolutePath,
        "--out-dir", generatedBindings.get().asFile.absolutePath,
    )
}

val generatedTypedEvents = layout.buildDirectory.dir("generated/typed-events/wasmWasiMain/kotlin")

val generateTypedEvents by tasks.registering {
    group = "build"
    description = "Generates the typed Events table from the event variant in event.wit."

    val eventWit = witDirectory.file("event.wit")
    inputs.file(eventWit)
    outputs.dir(generatedTypedEvents)

    doLast {
        val source = eventWit.asFile.readText()
        fun body(declaration: String): String =
            Regex("""$declaration \{(.*?)\n\s*\}""", RegexOption.DOT_MATCHES_ALL)
                .find(source)?.groupValues?.get(1)
                ?: error("event.wit has no `$declaration` declaration.")
        fun pascal(kebab: String) = kebab.split('-').joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }

        val cases = Regex("""^\s*([a-z0-9-]+)\(([a-z0-9-]+)\),?\s*$""", RegexOption.MULTILINE)
            .findAll(body("variant event")).map { it.groupValues[1] to it.groupValues[2] }.toList()
        val types = Regex("""^\s*([a-z0-9-]+),?\s*$""", RegexOption.MULTILINE)
            .findAll(body("enum event-type").lines().filterNot { it.trim().startsWith("//") }.joinToString("\n"))
            .map { it.groupValues[1] }.toSet()

        check(cases.isNotEmpty()) { "No events found in event.wit." }
        // The typed table pairs three names per event, so any irregularity must fail the build.
        cases.forEach { (case, payload) ->
            check(case in types) { "Event `$case` has no matching event-type entry." }
            check(payload == "$case-data") { "Event `$case` has the unexpected payload `$payload`." }
        }
        check(cases.map { it.first }.toSet() == types) {
            "event-type entries without an event variant: ${types - cases.map { it.first }.toSet()}"
        }

        val output = generatedTypedEvents.get().asFile.resolve("org/pumpkinmc/plugin/Events.kt")
        output.parentFile.mkdirs()
        output.writeText(buildString {
            appendLine("// Generated from event.wit by the generateTypedEvents task. DO NOT EDIT.")
            appendLine("package org.pumpkinmc.plugin")
            appendLine()
            appendLine("import org.pumpkinmc.api.Event")
            appendLine()
            appendLine("/** Every Pumpkin event as a typed [EventKind], for use with [PluginEvents.listen] and [PluginEvents.observe]. */")
            appendLine("object Events {")
            for ((case, payload) in cases) {
                val name = pascal(case)
                appendLine("    val $name: EventKind<Event.${pascal(payload)}> = EventKind(")
                appendLine("        Event.EventType.${case.replace('-', '_').uppercase()},")
                appendLine("        { Event.Event.$name(it) },")
                appendLine("        { (it as? Event.Event.$name)?.value },")
                appendLine("    )")
            }
            appendLine("}")
        })
    }
}

kotlin {
    sourceSets.named("wasmWasiMain") {
        kotlin.srcDir(generateWitBindings)
        kotlin.srcDir(generateTypedEvents)
    }
}

tasks.withType<Jar>().matching { it.name == "wasmWasiSourcesJar" }.configureEach {
    from(rootProject.layout.projectDirectory.dir("wit/v0.1")) {
        into("wit/v0.1")
    }
    from(rootProject.layout.projectDirectory.file("wasi_snapshot_preview1.reactor.wasm")) {
        into("wasi")
    }
}
