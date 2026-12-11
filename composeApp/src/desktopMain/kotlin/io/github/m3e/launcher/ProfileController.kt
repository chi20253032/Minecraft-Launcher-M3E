package io.github.m3e.launcher

import androidx.compose.runtime.mutableStateMapOf
import io.github.m3e.launcher.api.AuthMethod
import io.github.m3e.launcher.api.ContentKind
import io.github.m3e.launcher.core.Progress
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.Account
import io.github.m3e.launcher.model.Instance
import io.github.m3e.launcher.model.LoaderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Skins and capes of the signed-in players. */
class ProfileController(private val app: AppState) {
    private val scope get() = app.scope
    private val storage get() = app.storage
    private val progress get() = app.progress
    private val settings get() = app.settings
    private fun guarded(key: String?, block: suspend () -> Unit) = app.guarded(key, block)
    private fun notify(msg: String) = app.notify(msg)

    private val profileApi = io.github.m3e.launcher.api.ProfileApi(app.http)
    val byAccount = mutableStateMapOf<String, io.github.m3e.launcher.api.FullProfile>()

    private suspend fun freshToken(a: Account): String {
        val method = runCatching { AuthMethod.valueOf(a.authMethod) }.getOrDefault(AuthMethod.AZURE)
        val fresh = app.auth(method).ensureFresh(a)
        if (fresh !== a) app.saveAccount(fresh)
        return fresh.accessToken
    }

    private fun applyProfile(a: Account, p: io.github.m3e.launcher.api.FullProfile) {
        byAccount[a.uuid] = p
        val url = p.activeSkin?.url
        if (url != a.skinUrl) app.accounts.firstOrNull { it.uuid == a.uuid }?.let { app.saveAccount(it.copy(skinUrl = url)) }
    }

    fun loadProfile(a: Account) = guarded("profile") { applyProfile(a, profileApi.profile(freshToken(a))) }

    fun uploadSkin(a: Account, png: File, slim: Boolean) = guarded("profile") {
        progress["profile"] = Progress(tr("スキンをアップロード中"))
        val bytes = png.readBytes()
        val img = withContext(Dispatchers.IO) { javax.imageio.ImageIO.read(png) } ?: throw io.github.m3e.launcher.api.ApiException(tr("PNG 画像を選んでください"))
        if (img.width != 64 || (img.height != 64 && img.height != 32)) throw io.github.m3e.launcher.api.ApiException(tr("スキンは 64×64 (または 64×32) の PNG にしてください"))
        applyProfile(a, profileApi.uploadSkin(freshToken(a), bytes, slim))
        notify(tr("スキンを変更しました"))
    }

    fun resetSkin(a: Account) = guarded("profile") { applyProfile(a, profileApi.resetSkin(freshToken(a))); notify(tr("スキンを初期状態に戻しました")) }

    fun setCape(a: Account, capeId: String?) = guarded("profile") {
        val t = freshToken(a)
        applyProfile(a, if (capeId == null) profileApi.hideCape(t) else profileApi.showCape(t, capeId))
    }


}
