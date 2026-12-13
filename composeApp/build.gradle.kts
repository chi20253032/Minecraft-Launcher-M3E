import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.detekt)
}

detekt {
    // Static checks. Existing findings are recorded in the baseline; new code must not add more.
    source.setFrom("src/commonMain/kotlin", "src/desktopMain/kotlin")
    config.setFrom(rootProject.file("config/detekt.yml"))
    buildUponDefaultConfig = true
    baseline = file("detekt-baseline.xml")
    parallel = true
}

val appVersion = providers.gradleProperty("appVersion").get()

// Natives for the native file dialogs (nativefiledialog via LWJGL), for the OS being packaged
val lwjglNatives = run {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }
    when {
        "win" in os -> if (arm) "natives-windows-arm64" else "natives-windows"
        "mac" in os -> if (arm) "natives-macos-arm64" else "natives-macos"
        else -> if (arm) "natives-linux-arm64" else "natives-linux"
    }
}

kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        all {
            languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
            languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3Api")
        }
        commonMain.dependencies {
            implementation(project(":shared"))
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
                implementation(libs.lwjgl.core)
                implementation(libs.lwjgl.nfd)
                runtimeOnly("org.lwjgl:lwjgl:${libs.versions.lwjgl.get()}:$lwjglNatives")
                runtimeOnly("org.lwjgl:lwjgl-nfd:${libs.versions.lwjgl.get()}:$lwjglNatives")
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.ktor.client.mock)
                implementation(libs.coroutines.test)
                implementation(compose.desktop.uiTestJUnit4)
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "io.github.m3e.launcher.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Dm3e.version=$appVersion")
        nativeDistributions {
            // Windows: the M3E setup (packaging/windows) is the installer; the MSI is kept only so that
            // 1.1.0 copies (whose updater runs the release .msi) upgrade in place instead of reinstalling
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "M3E Launcher"
            packageVersion = appVersion.substringBefore("-") // installers need a plain x.y.z
            description = "Material 3 Expressive Minecraft launcher"
            modules("java.net.http", "jdk.crypto.ec", "java.sql", "java.naming", "jdk.naming.dns", "java.management", "jdk.management", "jdk.unsupported")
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
