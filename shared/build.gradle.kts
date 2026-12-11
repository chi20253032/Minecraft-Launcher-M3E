// Platform-independent code: API clients (Microsoft, Mojang, loaders, Modrinth, CurseForge), data models and i18n.
// No UI here, so a future Android/iOS app can reuse it.
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.detekt)
}

kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            // Only the runtime, for observable state (the selected language)
            api(compose.runtime)
            api(libs.ktor.client.core)
            api(libs.ktor.client.content.negotiation)
            api(libs.ktor.serialization.json)
            api(libs.coroutines.core)
            api(libs.serialization.json)
        }
    }
}

detekt {
    source.setFrom("src/commonMain/kotlin", "src/desktopMain/kotlin")
    config.setFrom(rootProject.file("config/detekt.yml"))
    buildUponDefaultConfig = true
    baseline = file("detekt-baseline.xml")
    parallel = true
}
