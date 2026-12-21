package io.github.m3e.launcher.core

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Deletes a file or folder. Unlike [File.deleteRecursively], a symbolic link is only unlinked: what it points to
 * (e.g. another launcher's game folder) is never touched. Returns false when something could not be deleted.
 */
fun File.deleteTree(): Boolean {
    if (!Files.exists(toPath(), LinkOption.NOFOLLOW_LINKS)) return true
    var ok = true
    fun delete(p: Path) { try { Files.delete(p) } catch (_: IOException) { ok = false } }
    Files.walkFileTree(toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { delete(file); return FileVisitResult.CONTINUE }
        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult { delete(file); return FileVisitResult.CONTINUE }
        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult { delete(dir); return FileVisitResult.CONTINUE }
    })
    return ok
}
