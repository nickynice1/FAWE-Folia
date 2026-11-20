import kotlin.system.exitProcess

pluginManagement {
    repositories {
        gradlePluginPortal()
        maven {
            name = "EngineHub Repository"
            url = uri("https://maven.enginehub.org/repo/")
        }
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositories {
        maven {
            name = "EngineHub Repository"
            url = uri("https://maven.enginehub.org/repo/")
            content {
                excludeGroup("net.kyori")
            }
        }
        mavenCentral()
    }
}

if (!File("$rootDir/.git").exists()) {
    logger.lifecycle("""
    **************************************************************************************
    You need to fork and clone this repository! Don't download a .zip file.
    If you need assistance, consult the GitHub docs: https://docs.github.com/get-started/quickstart/fork-a-repo
    **************************************************************************************
    """.trimIndent()
    ).also { exitProcess(1) }
}

logger.lifecycle("""
*******************************************
 You are building FastAsyncWorldEdit!

 If you encounter trouble:
 1) Read COMPILING.adoc if you haven't yet
 2) Try running 'build' in a separate Gradle run
 3) Use gradlew and not gradle
 4) If you still need help, ask on Discord! https://discord.gg/intellectualsites

 Output files will be in [subproject]/build/libs
*******************************************
""")

rootProject.name = "FastAsyncWorldEdit"

includeBuild("build-logic")

include("worldedit-libs")

// FAWE-Folia: Die Adapterliste laesst sich beim Bauen einschraenken, z. B.
//   ./gradlew build -PfaweAdapters=1_21_11
// Ohne die Eigenschaft ist die Liste identisch mit dem Upstream-Stand. Hintergrund: die
// paperweight-Einrichtung der Adapter 1_21_4/1_21_5/1_21_6 laeuft mit einer codebook/hypo-Version,
// die keine Java-25-Klassendateien lesen kann ("Unsupported class file major version 69"). Wer nur
// fuer Folia 1.21.11 baut, braucht sie ohnehin nicht.
val faweAdapters: List<String> = (providers.gradleProperty("faweAdapters").orNull
        ?: "1_21,1_21_4,1_21_5,1_21_6,1_21_9,1_21_11,26.1,26.2,26.3")
        .split(",")
        .map(String::trim)
        .filter(String::isNotEmpty)

faweAdapters.forEach {
    include("worldedit-bukkit:adapters:adapter-$it")
}

listOf("bukkit", "core", "cli").forEach {
    include("worldedit-libs:$it")
    include("worldedit-$it")
}
include("worldedit-libs:core:ap")


// enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
