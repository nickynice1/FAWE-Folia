// FAWE-Folia: Adapter ohne paperweight-userdev bauen.
//
// paperweight-userdev richtet das Dev-Bundle einmalig ein und dekompiliert dafuer den ganzen
// Minecraft-Server mit Vineflower (fester -Xmx2G, real gut 1,2 GB). Auf dem Bau-Rechner gilt fuer
// Builds ein Speicherdeckel von 1500 MB, darin ist diese Einrichtung nicht machbar (OOM-Kill
// reproduzierbar, auch einfaedig und mit kompakten Objektkoepfen).
//
// Ab Minecraft 26.1 ist der Server nicht mehr obfuskiert und die Adapter werden ohnehin nicht
// umgemappt (MOJANG_PRODUCTION). Uebersetzt wird deshalb direkt gegen den gepatchten Paper-Server
// (versions/<v>/paper-<v>.jar aus dem offiziellen Paperclip) plus dessen libraries/. Der Bytecode
// ist derselbe wie mit dem Dev-Bundle; geprueft per javap-Vergleich gegen die offizielle 2.16.2-Jar.
//
// Benutzung: -PfaweLokalerServer.<adapter>=<Ordner mit versions/ und libraries/>,
// z. B. -PfaweLokalerServer.26.3=/root/fawe-folia-fork/paper-server/26.3

plugins {
    `java-library`
    id("buildlogic.common")
    id("buildlogic.common-java")
}

repositories {
    maven {
        name = "EngineHub Repository"
        url = uri("https://maven.enginehub.org/repo/")
    }
    maven {
        name = "PaperMC"
        url = uri("https://repo.papermc.io/repository/maven-public/")
    }
    mavenCentral()
}

val lokalerServer = file(
    providers.gradleProperty("faweLokalerServer." + project.name.removePrefix("adapter-")).get()
)

dependencies {
    implementation(project(":worldedit-bukkit"))
    // Server zuerst: seine paper-api/adventure-Staende gewinnen vor denen von worldedit-bukkit.
    compileOnly(fileTree(lokalerServer.resolve("versions")) { include("**/*.jar") })
    compileOnly(fileTree(lokalerServer.resolve("libraries")) { include("**/*.jar") })
}

java {
    disableAutoTargetJvm()
}

tasks.named<Javadoc>("javadoc") {
    enabled = false
}
