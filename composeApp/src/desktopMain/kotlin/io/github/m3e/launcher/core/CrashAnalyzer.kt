package io.github.m3e.launcher.core

import io.github.m3e.launcher.i18n.tr
import java.io.File

/** A suggested fix the UI can apply with one click. */
sealed interface CrashFix {
    data class InstallMod(val modId: String) : CrashFix
    data object MoreMemory : CrashFix
    data object UseRecommendedJava : CrashFix
    data object OpenModsFolder : CrashFix
    data object Repair : CrashFix
    /** Go back to the mods of the newest snapshot that differs from now. */
    data object RollbackMods : CrashFix
    /** Skip the pre-launch dependency check once. */
    data object LaunchAnyway : CrashFix
}

data class Diagnosis(val title: String, val detail: String, val fix: CrashFix? = null)

/** Reads the game log and newest crash report and explains common failures. */
object CrashAnalyzer {
    fun analyze(log: List<String>, crashReport: File?): List<Diagnosis> {
        val text = (log.takeLast(3000) + (crashReport?.takeIf { it.isFile }?.readLines()?.take(400).orEmpty())).joinToString("\n")
        val out = mutableListOf<Diagnosis>()

        // Fabric / Quilt: "requires any version of fabric-api, which is missing!" / "Install fabric-api, any version."
        val missing = linkedSetOf<String>()
        Regex("""requires (?:version [^ ]+ |any version |version )?of (?:mod )?'?([a-z0-9_\-]+)'?[^,\n]*, which is missing""").findAll(text).forEach { missing += it.groupValues[1] }
        Regex("""- Install ([a-z0-9_\-]+), """).findAll(text).forEach { missing += it.groupValues[1] }
        // Forge / NeoForge: "Mod ID: 'xyz', Requested by: 'abc'"
        Regex("""Mod ID: '([a-z0-9_\-]+)', Requested by: '([^']+)'""").findAll(text).forEach { missing += it.groupValues[1] }
        missing.removeAll(setOf("minecraft", "java", "fabricloader", "forge", "neoforge", "quilt_loader"))
        missing.forEach { id ->
            out += Diagnosis(tr("前提 Mod「{0}」がありません", id), tr("この Mod を必要とする Mod が入っています。追加すると直ることがあります。"), CrashFix.InstallMod(id))
        }

        Regex("""(?i)(?:requires|depends on) (?:version )?.*?minecraft.*?(\d+\.\d+(?:\.\d+)?)""").find(text)?.takeIf { "which is missing" in text || "Incompatible mods found" in text }
            ?.let { out += Diagnosis(tr("Minecraft のバージョンに対応していない Mod があります"), it.value.take(200), CrashFix.OpenModsFolder) }

        if ("Incompatible mod set" in text || "Incompatible mods found" in text || "breaks" in text && "fabric" in text.lowercase())
            if (out.isEmpty()) out += Diagnosis(tr("互換性のない Mod の組み合わせです"), firstLine(text, "Incompatible") ?: "", CrashFix.OpenModsFolder)

        Regex("""Found (?:a )?duplicate mods?:?(.*)""", RegexOption.IGNORE_CASE).find(text)?.let {
            out += Diagnosis(tr("同じ Mod が重複しています"), it.value.take(200), CrashFix.OpenModsFolder)
        }

        Regex("""Mixin apply (?:failed|for mod) ([a-z0-9_\-]+)""").find(text)?.let {
            out += Diagnosis(tr("Mod「{0}」が他の Mod と衝突しています", it.groupValues[1]), tr("その Mod を無効にするか、更新してください。"), CrashFix.OpenModsFolder)
        }

        if ("UnsupportedClassVersionError" in text || "has been compiled by a more recent version of the Java Runtime" in text)
            out += Diagnosis(tr("Java のバージョンが合っていません"), tr("インスタンスの設定で Java のパスを空欄 (自動) に戻すと、正しい Java が使われます。"), CrashFix.UseRecommendedJava)

        if ("java.lang.OutOfMemoryError" in text || "Could not reserve enough space" in text)
            out += Diagnosis(tr("メモリが足りません"), tr("割り当てメモリを増やしてください。Mod が多いほど多くのメモリが必要です。"), CrashFix.MoreMemory)

        if ("Pixel format not accelerated" in text || "GLFW error 65542" in text || "WGL: The driver does not appear to support OpenGL" in text)
            out += Diagnosis(tr("グラフィックドライバーの問題です"), tr("GPU のドライバーを最新にしてください。ノート PC では高性能 GPU で起動する設定も確認してください。"))

        if ("java.util.zip.ZipException" in text || "invalid LOC header" in text || "Failed to read the jar" in text)
            out += Diagnosis(tr("壊れたファイルがあります"), tr("「ファイルを修復」を実行してください。"), CrashFix.Repair)

        return out.distinctBy { it.title }
    }

    private fun firstLine(text: String, needle: String) = text.lineSequence().firstOrNull { needle in it }?.trim()?.take(200)
}
