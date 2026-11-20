import io.papermc.paperweight.userdev.PaperweightUserDependenciesExtension

// FAWE-Folia: mit -PfaweLokalerServer.26.3=<Ordner> ohne paperweight gegen den gepatchten Paper-Server
// bauen (siehe buildlogic.adapter-lokal), sonst wie upstream ueber das Dev-Bundle.
val faweLokal = providers.gradleProperty("faweLokalerServer.26.3").isPresent
apply(plugin = if (faweLokal) "buildlogic.adapter-lokal" else "buildlogic.adapter")

// workaround LeafPile providing wrong snakeyaml version
configurations.named("testRuntimeClasspath") {
    exclude(group = "org.yaml", module = "snakeyaml")
}

dependencies {
    // https://artifactory.papermc.io/ui/native/universe/io/papermc/paper/dev-bundle/
    if (!faweLokal) {
        the<PaperweightUserDependenciesExtension>().paperDevBundle("26.3.build.+")
    }
    "testRuntimeOnly"(libs.snakeyaml) {
        because("Keep adapter tests on Bukkit's SnakeYaml while excluding LeafPile's conflicting transitive version")
    }
}
