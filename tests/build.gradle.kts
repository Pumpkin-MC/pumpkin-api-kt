import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.TestReport

plugins {
    kotlin("jvm") version "2.4.0"
}

repositories { mavenCentral() }

dependencies {
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val helperSources = mapOf(
    "repeating-tasks" to listOf("SuspendDriver.kt", "PluginTasks.kt", "ScheduledTask.kt", "HandlerRegistry.kt"),
    "event-listeners" to listOf("SuspendDriver.kt", "EventKind.kt", "PluginEvents.kt", "EventListener.kt", "HandlerRegistry.kt"),
    "commands" to listOf("SuspendDriver.kt", "PluginCommands.kt", "HandlerRegistry.kt"),
    "ai-goals" to listOf("SuspendDriver.kt", "AiGoal.kt", "PluginAiGoals.kt", "HandlerRegistry.kt"),
    "world-generators" to listOf("SuspendDriver.kt", "PluginWorldGenerators.kt", "HandlerRegistry.kt"),
    "ipc" to listOf("SuspendDriver.kt", "PluginIpc.kt"),
    "resource-helpers" to listOf("InventoryExtensions.kt"),
    "lifecycle" to listOf("SuspendDriver.kt", "CallbackErrors.kt", "PluginCleanup.kt", "PumpkinPlugin.kt", "PluginTasks.kt", "ScheduledTask.kt", "HandlerRegistry.kt"),
)

// Shared doubles are added only to the suites that compile production code needing them.
val sharedDoubles = mapOf("lifecycle" to listOf("org/pumpkinmc/api/Logging.kt"))

// Binding doubles have identical public names but different instrumentation.
// Keep their classpaths separate within this build, rather than running seven builds.
val unitTests = helperSources.mapNotNull { (area, files) ->
    val directory = file("src/unit/$area/kotlin")
    if (!directory.isDirectory) return@mapNotNull null
    val suiteName = area.split('-').let { it.first() + it.drop(1).joinToString("") { word -> word.replaceFirstChar(Char::uppercaseChar) } }
    val sources = sourceSets.create(suiteName)
    configurations[sources.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
    configurations[sources.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())
    kotlin.sourceSets.named(suiteName) {
        kotlin.setSrcDirs(listOf(directory, "../api/src/wasmWasiMain/kotlin", "src/unit/shared/kotlin"))
        kotlin.include(files.map { "org/pumpkinmc/plugin/$it" })
        kotlin.include(sharedDoubles[area].orEmpty())
        kotlin.include(fileTree(directory).matching { include("**/*.kt") }.files.map { it.relativeTo(directory).invariantSeparatorsPath })
    }
    tasks.register<Test>("${suiteName}Test") {
        group = "verification"
        description = "Runs the $area unit tests."
        testClassesDirs = sources.output.classesDirs
        classpath = sources.runtimeClasspath
        useJUnitPlatform()
    }
}

val unitTestReport = tasks.register<TestReport>("unitTestReport") {
    destinationDirectory.set(layout.buildDirectory.dir("reports/unit-tests"))
    testResults.from(unitTests)
}

tasks.register("unitTest") {
    group = "verification"
    description = "Runs all available Kotlin helper unit suites and writes their combined report."
    dependsOn(unitTests)
    finalizedBy(unitTestReport)
}

tasks.named<Test>("test") {
    dependsOn(unitTests)
    useJUnitPlatform()
    finalizedBy(unitTestReport)
}

tasks.named("check") { dependsOn("unitTest") }
