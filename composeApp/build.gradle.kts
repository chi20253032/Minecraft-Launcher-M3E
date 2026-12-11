import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

val appVersion = providers.gradleProperty("appVersion").get()

kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        all {
            languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
            languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3Api")
        }
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.icons)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.json)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.ktor.client.cio)
                implementation(libs.coroutines.swing)
                implementation(libs.sqlite.jdbc)
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.ktor.client.mock)
                implementation(libs.coroutines.test)
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "io.github.m3e.launcher.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Dm3e.version=$appVersion")
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "M3E Launcher"
            packageVersion = appVersion
            description = "Material 3 Expressive Minecraft launcher"
            modules("java.net.http", "jdk.crypto.ec", "java.sql", "java.naming", "jdk.naming.dns", "java.management", "jdk.management")
            windows {
                menu = true
                shortcut = true
                perUserInstall = true
                // Fixed so that newer MSIs upgrade the installed version in place.
                upgradeUuid = "6f1c2f0e-5b7a-4d3e-9a51-3c2b8e0d4a17"
            }
            macOS { bundleID = "io.github.m3e.launcher" }
            linux { shortcut = true }
        }
    }
}
