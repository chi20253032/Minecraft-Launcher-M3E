package io.github.m3e.launcher.core

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Launcher log at <data>/logs/launcher.log (rotated at 5 MB, one old file kept). Tokens must never be logged. */
object Log {
    private var file: File? = null
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun init(dir: File) {
        dir.mkdirs()
        val f = File(dir, "launcher.log")
        if (f.length() > 5L shl 20) f.renameTo(File(dir, "launcher.old.log").also { it.delete() })
        file = f
        i("M3E Launcher ${Updater.currentVersion} on ${System.getProperty("os.name")} ${System.getProperty("os.arch")}, Java ${System.getProperty("java.version")}")
    }

    val path: File? get() = file

    fun i(msg: String) = write("INFO", msg)
    fun w(msg: String) = write("WARN", msg)
    fun e(msg: String, t: Throwable? = null) = write("ERROR", msg + (t?.let { "\n" + stackTrace(it) } ?: ""))

    fun stackTrace(t: Throwable): String = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()

    @Synchronized private fun write(level: String, msg: String) {
        val line = "${LocalDateTime.now().format(fmt)} [$level] $msg\n"
        runCatching { file?.appendText(line) }
        if (level == "ERROR") System.err.print(line)
    }
}
