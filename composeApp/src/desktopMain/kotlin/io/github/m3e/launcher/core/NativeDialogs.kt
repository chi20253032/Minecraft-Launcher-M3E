package io.github.m3e.launcher.core

import org.lwjgl.PointerBuffer
import org.lwjgl.system.MemoryStack
import org.lwjgl.util.nfd.NFDFilterItem
import org.lwjgl.util.nfd.NativeFileDialog.NFD_CANCEL
import org.lwjgl.util.nfd.NativeFileDialog.NFD_FreePath
import org.lwjgl.util.nfd.NativeFileDialog.NFD_Init
import org.lwjgl.util.nfd.NativeFileDialog.NFD_OKAY
import org.lwjgl.util.nfd.NativeFileDialog.NFD_OpenDialog
import org.lwjgl.util.nfd.NativeFileDialog.NFD_PickFolder
import org.lwjgl.util.nfd.NativeFileDialog.NFD_Quit
import org.lwjgl.util.nfd.NativeFileDialog.NFD_SaveDialog
import java.io.File

/**
 * The OS's own file dialogs: the modern Explorer dialog (IFileDialog) on Windows, NSOpenPanel on macOS and
 * GTK on Linux. Each call returns the chosen file, [CANCELLED], or null when native dialogs are unavailable
 * (the caller then falls back to the AWT/Swing dialog).
 */
object NativeDialogs {
    val CANCELLED = File("\u0000cancelled")
    @Volatile private var broken = false

    fun open(title: String, extensions: List<String>): File? = dialog {
        val stack = MemoryStack.stackPush()
        stack.use {
            val exts = extensions.map { it.trimStart('.') }.filter { it.isNotEmpty() }
            val filters = if (exts.isEmpty()) null else NFDFilterItem.malloc(1, stack).also {
                it[0].name(stack.UTF8(title)).spec(stack.UTF8(exts.joinToString(",")))
            }
            pick { out -> NFD_OpenDialog(out, filters, null as CharSequence?) }
        }
    }

    fun save(suggested: String): File? = dialog {
        pick { out -> NFD_SaveDialog(out, null, null as CharSequence?, suggested) }
    }

    fun folder(): File? = dialog { pick { out -> NFD_PickFolder(out, null as CharSequence?) } }

    /** Runs the dialog on its own thread (COM needs a fresh single-threaded apartment on Windows). */
    private fun dialog(block: () -> File?): File? {
        if (broken) return null
        var result: File? = null
        val t = Thread {
            result = try {
                if (NFD_Init() != NFD_OKAY) { broken = true; null } else try { block() } finally { NFD_Quit() }
            } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) { // missing natives or GTK
                Log.w("Native file dialog unavailable: $e"); broken = true; null
            }
        }
        t.start(); t.join()
        return result
    }

    private fun pick(call: (PointerBuffer) -> Int): File? {
        val stack = MemoryStack.stackPush()
        return stack.use {
            val out = stack.mallocPointer(1)
            when (call(out)) {
                NFD_OKAY -> { val p = out.getStringUTF8(0); NFD_FreePath(out.get(0)); File(p) }
                NFD_CANCEL -> CANCELLED
                else -> null
            }
        }
    }
}
