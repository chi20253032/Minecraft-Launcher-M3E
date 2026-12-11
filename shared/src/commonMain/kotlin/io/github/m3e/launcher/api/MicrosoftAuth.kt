package io.github.m3e.launcher.api

import io.github.m3e.launcher.i18n.tr

import io.github.m3e.launcher.model.Account
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

@Serializable
data class DeviceCode(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_uri") val verificationUri: String,
    @SerialName("expires_in") val expiresIn: Int,
    val interval: Int = 5,
    val message: String = "",
)

@Serializable
private data class MsToken(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
)

@Serializable
private data class McLogin(
    @SerialName("access_token") val accessToken: String,
    @SerialName("expires_in") val expiresIn: Long,
)

@Serializable
data class McProfile(val id: String, val name: String, val skins: List<Skin> = emptyList()) {
    @Serializable
    data class Skin(val url: String, val state: String = "", val variant: String = "")
}

/**
 * Official Microsoft account sign-in:
 * MSA (OAuth device code) -> Xbox Live -> XSTS -> Minecraft Services, then checks game ownership.
 *
 * [clientId] must be an Azure (Entra ID) application that Mojang has approved for the Minecraft API.
 */
/** How the Microsoft account token is obtained. */
enum class AuthMethod {
    /** Your own Azure app (approved by Mojang): the officially supported route. */
    AZURE,
    /**
     * Compatibility login that reuses the client ID of Minecraft for Nintendo Switch on the legacy
     * login.live.com endpoint. Used by several well-known launchers, but not approved for third-party
     * launchers: Microsoft may block it at any time. Opt-in only.
     */
    COMPAT,
}

class MicrosoftAuth(private val http: HttpClient, clientId: String, private val method: AuthMethod = AuthMethod.AZURE) {
    private val clientId = if (method == AuthMethod.COMPAT) COMPAT_CLIENT_ID else clientId
    private val deviceCodeUrl = if (method == AuthMethod.COMPAT) "https://login.live.com/oauth20_connect.srf"
        else "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode"
    private val tokenUrl = if (method == AuthMethod.COMPAT) "https://login.live.com/oauth20_token.srf"
        else "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
    private val scope = if (method == AuthMethod.COMPAT) "service::user.auth.xboxlive.com::MBI_SSL" else "XboxLive.signin offline_access"
    /** Azure (v2) tokens are passed as "d=", legacy MBI_SSL tokens as "t=". */
    private val rpsPrefix = if (method == AuthMethod.COMPAT) "t=" else "d="

    suspend fun requestDeviceCode(): DeviceCode {
        requireClientId()
        val res = http.submitForm(deviceCodeUrl, parameters {
            append("client_id", clientId)
            append("scope", scope)
            if (method == AuthMethod.COMPAT) append("response_type", "device_code")
        })
        if (!res.status.isSuccess()) {
            val body = runCatching { res.bodyAsText() }.getOrDefault("")
            throw ApiException(
                if (method == AuthMethod.COMPAT && (res.status.value in listOf(400, 401, 403) || "unauthorized_client" in body || "invalid_client" in body))
                    tr("互換ログインの方式が Microsoft 側で使えなくなった可能性があります ({0})。通信環境に問題がなければ、自分の Azure クライアント ID を設定してください", res.status.value)
                else tr("デバイスコードの取得に失敗しました: {0}", res.status),
                res.status.value,
            )
        }
        return res.body()
    }

    /** Polls the token endpoint until the user finishes signing in, then completes the full chain. */
    suspend fun completeDeviceCode(code: DeviceCode): Account {
        var interval = code.interval.coerceAtLeast(1) * 1000L
        val deadline = currentMillis() + code.expiresIn * 1000L
        while (currentMillis() < deadline) {
            delay(interval)
            val token: MsToken = http.submitForm(tokenUrl, parameters {
                append("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                append("client_id", clientId)
                append("device_code", code.deviceCode)
            }).body()
            when (token.error) {
                null -> return loginWithMsToken(token.accessToken!!, token.refreshToken!!)
                "authorization_pending" -> Unit
                "slow_down" -> interval += 5000
                "authorization_declined" -> throw ApiException(tr("サインインがキャンセルされました"))
                "expired_token" -> throw ApiException(tr("コードの有効期限が切れました。やり直してください"))
                else -> throw ApiException(token.errorDescription ?: token.error)
            }
        }
        throw ApiException(tr("コードの有効期限が切れました。やり直してください"))
    }

    /** Refreshes the Minecraft access token if it is about to expire. */
    suspend fun ensureFresh(account: Account): Account {
        if (account.accessToken.isNotEmpty() && account.accessTokenExpiresAt - currentMillis() > 5 * 60_000) return account
        requireClientId()
        val token: MsToken = http.submitForm(tokenUrl, parameters {
            append("grant_type", "refresh_token")
            append("client_id", clientId)
            append("refresh_token", account.refreshToken)
            append("scope", scope)
        }).body()
        if (token.error != null) throw ApiException(tr("再ログインが必要です ({0})", token.error))
        return loginWithMsToken(token.accessToken!!, token.refreshToken ?: account.refreshToken)
    }

    private suspend fun loginWithMsToken(msAccess: String, refresh: String): Account {
        // 1. Xbox Live
        val xbl = http.post("https://user.auth.xboxlive.com/user/authenticate") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                putJsonObject("Properties") {
                    put("AuthMethod", "RPS")
                    put("SiteName", "user.auth.xboxlive.com")
                    put("RpsTicket", rpsPrefix + msAccess)
                }
                put("RelyingParty", "http://auth.xboxlive.com")
                put("TokenType", "JWT")
            })
        }
        if (!xbl.status.isSuccess()) throw ApiException(tr("Xbox Live 認証に失敗しました: {0}", xbl.status))
        val xblJson = xbl.body<JsonObject>()
        val xblToken = xblJson["Token"]!!.jsonPrimitive.content
        val uhs = xblJson["DisplayClaims"]!!.jsonObject["xui"]!!.jsonArray[0].jsonObject["uhs"]!!.jsonPrimitive.content

        // 2. XSTS
        val xsts = http.post("https://xsts.auth.xboxlive.com/xsts/authorize") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                putJsonObject("Properties") {
                    put("SandboxId", "RETAIL")
                    put("UserTokens", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(xblToken)) })
                }
                put("RelyingParty", "rp://api.minecraftservices.com/")
                put("TokenType", "JWT")
            })
        }
        val xstsJson = xsts.body<JsonObject>()
        if (!xsts.status.isSuccess()) {
            val xerr = xstsJson["XErr"]?.jsonPrimitive?.longOrNull
            throw ApiException(xstsErrorMessage(xerr))
        }
        val xstsToken = xstsJson["Token"]!!.jsonPrimitive.content

        // 3. Minecraft Services
        val mc = http.post("https://api.minecraftservices.com/authentication/login_with_xbox") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("identityToken", "XBL3.0 x=$uhs;$xstsToken") })
        }
        if (mc.status.value == 403) throw ApiException(
            if (method == AuthMethod.COMPAT) tr("互換ログインが Minecraft 側で拒否されました (403)。方式が塞がれた可能性があります。自分の Azure クライアント ID の利用を検討してください")
            else tr("この Azure アプリは Minecraft API の利用が承認されていません (403)。Mojang の申請フォームから承認を受けてください"))
        if (mc.status.value == 429) throw ApiException(tr("ログインの試行が多すぎます。数分待ってからやり直してください"))
        if (!mc.status.isSuccess()) throw ApiException(tr("Minecraft へのログインに失敗しました: {0}", mc.status))
        val login = mc.body<McLogin>()

        // 4. Ownership check (entitlements). Game Pass owners also receive entitlements.
        val ent = http.get("https://api.minecraftservices.com/entitlements/mcstore") { bearerAuth(login.accessToken) }.body<JsonObject>()
        val items = ent["items"]?.jsonArray.orEmpty()
        if (items.isEmpty()) throw ApiException(tr("このアカウントは Minecraft: Java Edition を所有していません。購入後に再度お試しください"))

        // 5. Profile
        val profRes = http.get("https://api.minecraftservices.com/minecraft/profile") { bearerAuth(login.accessToken) }
        if (profRes.status.value == 404) throw ApiException(tr("Minecraft のプロフィールがありません。公式サイトでプレイヤー名を作成してください"))
        val profile = profRes.body<McProfile>()
        return Account(
            authMethod = method.name,
            uuid = profile.id,
            name = profile.name,
            refreshToken = refresh,
            accessToken = login.accessToken,
            accessTokenExpiresAt = currentMillis() + login.expiresIn * 1000,
            skinUrl = profile.skins.firstOrNull { it.state == "ACTIVE" }?.url ?: profile.skins.firstOrNull()?.url,
        )
    }

    private fun requireClientId() {
        if (clientId.isBlank()) throw ApiException(tr("Azure アプリのクライアント ID が未設定です。設定画面で入力してください"))
    }

    companion object {
        /** Client ID of Minecraft for Nintendo Switch (see [AuthMethod.COMPAT]). */
        const val COMPAT_CLIENT_ID = "00000000441cc96b"

        fun xstsErrorMessage(code: Long?): String = when (code) {
            2148916233 -> tr("このMicrosoftアカウントには Xbox アカウントがありません。xbox.com でプロフィールを作成してください")
            2148916235 -> tr("お住まいの地域では Xbox Live を利用できません")
            2148916236, 2148916237 -> tr("成人確認が必要です (韓国の規制)")
            2148916238 -> tr("未成年のアカウントです。保護者がファミリーグループに追加する必要があります")
            else -> tr("XSTS 認証に失敗しました (XErr={0})", code)
        }
    }
}

expect fun currentMillis(): Long
