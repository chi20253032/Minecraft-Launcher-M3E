package io.github.m3e.launcher.api

import io.github.m3e.launcher.i18n.tr
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable

@Serializable
data class FullProfile(val id: String, val name: String, val skins: List<SkinInfo> = emptyList(), val capes: List<CapeInfo> = emptyList()) {
    val activeSkin get() = skins.firstOrNull { it.state == "ACTIVE" } ?: skins.firstOrNull()
    val activeCape get() = capes.firstOrNull { it.state == "ACTIVE" }
}

@Serializable data class SkinInfo(val id: String = "", val url: String, val state: String = "", val variant: String = "CLASSIC")
@Serializable data class CapeInfo(val id: String, val url: String, val state: String = "", val alias: String = "")

/** Minecraft profile endpoints: skins and capes for the signed-in player. */
class ProfileApi(private val http: HttpClient) {
    private val base = "https://api.minecraftservices.com/minecraft/profile"

    suspend fun profile(token: String): FullProfile = http.get(base) { bearerAuth(token) }.check().body()

    /** Uploads a 64x64 (or legacy 64x32) PNG. [slim] selects the 3-pixel-arm model. */
    suspend fun uploadSkin(token: String, png: ByteArray, slim: Boolean): FullProfile =
        http.post(token, MultiPartFormDataContent(formData {
            append("variant", if (slim) "slim" else "classic")
            append("file", png, Headers.build {
                append(HttpHeaders.ContentType, "image/png")
                append(HttpHeaders.ContentDisposition, "filename=\"skin.png\"")
            })
        }))

    suspend fun resetSkin(token: String): FullProfile = http.delete("$base/skins/active") { bearerAuth(token) }.check().body()

    suspend fun showCape(token: String, capeId: String): FullProfile = http.put("$base/capes/active") {
        bearerAuth(token); contentType(ContentType.Application.Json); setBody("""{"capeId":"$capeId"}""")
    }.check().body()

    suspend fun hideCape(token: String): FullProfile = http.delete("$base/capes/active") { bearerAuth(token) }.check().body()

    private suspend fun HttpClient.post(token: String, body: MultiPartFormDataContent): FullProfile =
        this.post("$base/skins") { bearerAuth(token); setBody(body) }.check().body()

    private suspend fun HttpResponse.check(): HttpResponse {
        if (status.isSuccess()) return this
        val text = runCatching { bodyAsText() }.getOrDefault("")
        throw ApiException(when (status.value) {
            401 -> tr("ログインの有効期限が切れました。もう一度ログインしてください")
            429 -> tr("短時間に変更しすぎました。少し待ってから試してください")
            else -> tr("プロフィールを変更できませんでした ({0}) {1}", status.value, text.take(200))
        })
    }
}

