package io.github.m3e.launcher.core

import java.io.File

enum class Os(val mojang: String) { WINDOWS("windows"), MAC("osx"), LINUX("linux") }

object Platform {
    val os: Os = System.getProperty("os.name").lowercase().let {
        when {
            it.contains("win") -> Os.WINDOWS
            it.contains("mac") || it.contains("darwin") -> Os.MAC
            else -> Os.LINUX
        }
    }
    val arch: String = System.getProperty("os.arch").lowercase()
    val isArm64 = arch == "aarch64" || arch == "arm64"
    val is64 = arch.contains("64")
    val home: File = File(System.getProperty("user.home"))

    /** Per-user application data directory (AppData / Application Support / XDG). */
    val dataHome: File = when (os) {
        Os.WINDOWS -> File(System.getenv("APPDATA") ?: "${home}/AppData/Roaming")
        Os.MAC -> File(home, "Library/Application Support")
        Os.LINUX -> File(System.getenv("XDG_DATA_HOME") ?: "${home}/.local/share")
    }

    val classpathSeparator: String = File.pathSeparator

    /** Key used in Mojang's java-runtime index. */
    val javaRuntimePlatform: String = when (os) {
        Os.WINDOWS -> if (isArm64) "windows-arm64" else if (is64) "windows-x64" else "windows-x86"
        Os.MAC -> if (isArm64) "mac-os-arm64" else "mac-os"
        Os.LINUX -> if (is64) "linux" else "linux-i386"
    }

    fun openInBrowser(url: String) {
        runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }.recoverCatching {
            val cmd = when (os) { Os.WINDOWS -> listOf("rundll32", "url.dll,FileProtocolHandler", url); Os.MAC -> listOf("open", url); Os.LINUX -> listOf("xdg-open", url) }
            ProcessBuilder(cmd).start()
        }
    }

    fun openFolder(dir: File) {
        dir.mkdirs()
        runCatching { java.awt.Desktop.getDesktop().open(dir) }.recoverCatching {
            val cmd = when (os) { Os.WINDOWS -> listOf("explorer", dir.path); Os.MAC -> listOf("open", dir.path); Os.LINUX -> listOf("xdg-open", dir.path) }
            ProcessBuilder(cmd).start()
        }
    }

    fun openFile(f: File) {
        runCatching { java.awt.Desktop.getDesktop().open(f) }.recoverCatching {
            val cmd = when (os) { Os.WINDOWS -> listOf("cmd", "/c", "start", "", f.path); Os.MAC -> listOf("open", f.path); Os.LINUX -> listOf("xdg-open", f.path) }
            ProcessBuilder(cmd).start()
        }
    }

    /** Puts an image file on the system clipboard. */
    fun copyImage(f: File) {
        runCatching {
            val img = javax.imageio.ImageIO.read(f) ?: return
            val t = object : java.awt.datatransfer.Transferable {
                override fun getTransferDataFlavors() = arrayOf(java.awt.datatransfer.DataFlavor.imageFlavor)
                override fun isDataFlavorSupported(fl: java.awt.datatransfer.DataFlavor) = fl == java.awt.datatransfer.DataFlavor.imageFlavor
                override fun getTransferData(fl: java.awt.datatransfer.DataFlavor): Any = img
            }
            java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(t, null)
        }
    }
}
