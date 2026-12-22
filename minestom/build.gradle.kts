plugins {
    id("gg.grounds.kotlin-conventions")
    id("com.github.gmazzo.buildconfig")
}

buildConfig {
    className("BuildInfo")
    packageName("gg.grounds.player.settings.minestom")
    useKotlinOutput()
    buildConfigField("String", "VERSION", "\"${project.version}\"")
}

repositories {
    maven {
        url = uri("https://maven.pkg.github.com/groundsgg/*")
        credentials {
            username = providers.gradleProperty("github.user").get()
            password = providers.gradleProperty("github.token").get()
        }
    }
}

dependencies {
    implementation(project(":common"))
    implementation("gg.grounds:library-minigame-api-minestom:0.6.0")
    implementation("io.nats:jnats:2.27.0")
    testImplementation("org.testcontainers:testcontainers:2.0.5")
    api("gg.grounds:grounds-minestom-runtime-runtime-api:0.4.0")
    compileOnly("net.minestom:minestom:2026.12.17a-26.4.1")
    // library-i18n renders MiniMessage, which Minestom does not bring, so it ships with the module.
    // The version tracks Minestom's own Adventure.
    implementation("net.kyori:adventure-text-minimessage:5.2.0")

    testImplementation("net.minestom:minestom:2026.12.17a-26.4.1")
    // DefaultServiceRegistry, for a GroundsServerContext in tests.
    testImplementation("gg.grounds:library-jvm-modules-module-core:0.1.0")
    testImplementation(kotlin("test"))
    testImplementation("org.mockito:mockito-core:5.25.0")
    testImplementation("org.junit.jupiter:junit-jupiter-api:6.1.3")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:6.1.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.1.3")
}

// Both lobby and player name this subproject "minestom". In a local composite Gradle would
// otherwise select just one of the two gg.grounds:minestom modules for the host.
if (providers.gradleProperty("spielehubPlayerSources").isPresent) {
    group = "gg.grounds.player.local"
    base.archivesName.set("plugin-player-minestom")
}
