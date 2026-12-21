package io.github.m3e.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.m3e.launcher.core.FullBackup
import io.github.m3e.launcher.core.PlayLog
import io.github.m3e.launcher.core.PlaySession
import io.github.m3e.launcher.core.Progress
import io.github.m3e.launcher.core.StorageCleaner
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.ui.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** Play records, the full backup and the storage clean-up. */
class DataController(private val app: AppState) {
    private val log = PlayLog(File(app.storage.root, FullBackup.PLAY_LOG))
    private val backup = FullBackup(app.storage)
    private val cleaner = StorageCleaner(app.storage)

    /** Changes whenever a session was added, so screens reload. */
    var playLogVersion by mutableIntStateOf(0); private set
    /** Unused files found by the last [scanStorage], or null before the first one. */
    var cleanable by mutableStateOf<List<StorageCleaner.Item>?>(null); private set

    fun sessions(): List<PlaySession> = log.load()

    fun addSession(inst: Instance, start: Long, ms: Long) {
        log.add(PlaySession(inst.id, inst.name, start, ms))
        playLogVersion++
    }

    private val idle get() = app.running.isEmpty() && app.progress.isEmpty()
    private fun mb(bytes: Long) = (bytes shr 20).toInt()

    fun createBackup(out: File, worldBackups: Boolean) {
        if (!idle) { app.notify(tr("ゲームやほかの処理が終わってから実行してください")); return }
        app.guarded(KEY) {
            val stage = tr("バックアップを作成中")
            app.progress[KEY] = Progress(stage)
            withContext(Dispatchers.IO) {
                val ctx = currentCoroutineContext()
                backup.create(out, app.instances.toList(), app.settings, worldBackups) { d, t -> ctx.ensureActive(); app.progress[KEY] = Progress(stage, mb(d), mb(t).coerceAtLeast(1), d) }
            }
            app.notify(tr("{0} を作成しました", out.name))
        }
    }

    fun restoreBackup(zip: File, withSettings: Boolean) {
        if (!idle) { app.notify(tr("ゲームやほかの処理が終わってから実行してください")); return }
        app.guarded(KEY) {
            val stage = tr("バックアップから復元中")
            app.progress[KEY] = Progress(stage)
            val r = withContext(Dispatchers.IO) {
                val ctx = currentCoroutineContext()
                backup.restore(zip) { d, t -> ctx.ensureActive(); app.progress[KEY] = Progress(stage, mb(d), mb(t).coerceAtLeast(1), d) }.also { log.merge(it.sessions) }
            }
            app.instances.addAll(0, r.instances)
            r.settings?.takeIf { withSettings }?.let { saved -> app.updateSettings { FullBackup.merged(it, saved) } }
            playLogVersion++
            app.notify(tr("{0} 件のインスタンスを復元しました", r.instances.size))
        }
    }

    suspend fun backupInfo(zip: File) = withContext(Dispatchers.IO) { backup.info(zip) }

    fun scanStorage() = app.guarded("scan") {
        app.progress["scan"] = Progress(tr("使っていないファイルを確認中"))
        cleanable = withContext(Dispatchers.IO) { cleaner.scan(app.instances.toList()) }
    }

    fun clean(items: List<StorageCleaner.Item>) {
        if (!idle) { app.notify(tr("ゲームやほかの処理が終わってから実行してください")); return }
        app.guarded("scan") {
            app.progress["scan"] = Progress(tr("削除中"))
            val (freed, left) = withContext(Dispatchers.IO) { cleaner.delete(items) to cleaner.scan(app.instances.toList()) }
            cleanable = left
            app.notify(tr("{0} を空けました", formatBytes(freed)))
        }
    }

    companion object { const val KEY = "fullbackup" }
}
