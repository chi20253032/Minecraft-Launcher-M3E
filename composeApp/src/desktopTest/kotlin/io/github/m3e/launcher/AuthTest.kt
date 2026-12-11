package io.github.m3e.launcher

import io.github.m3e.launcher.api.ApiException
import io.github.m3e.launcher.api.MicrosoftAuth
import io.github.m3e.launcher.api.launcherDefaults
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.http.formUrlEncode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AuthTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(owned: Boolean, pendingPolls: Int = 1, onRequest: (HttpRequestData) -> Unit = {}): HttpClient {
        var polls = 0
        val engine = MockEngine { req ->
            onRequest(req)
            when (req.url.toString()) {
                "https://login.live.com/oauth20_connect.srf",
                "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode" ->
                    respond("""{"device_code":"dc","user_code":"ABCD-EFGH","verification_uri":"https://microsoft.com/link","expires_in":900,"interval":0}""", headers = json)
                "https://login.live.com/oauth20_token.srf",
                "https://login.microsoftonline.com/consumers/oauth2/v2.0/token" ->
                    if (polls++ < pendingPolls) respond("""{"error":"authorization_pending"}""", HttpStatusCode.BadRequest, json)
                    else respond("""{"access_token":"ms","refresh_token":"rt"}""", headers = json)
                "https://user.auth.xboxlive.com/user/authenticate" ->
                    respond("""{"Token":"xbl","DisplayClaims":{"xui":[{"uhs":"uhs1"}]}}""", headers = json)
                "https://xsts.auth.xboxlive.com/xsts/authorize" ->
                    respond("""{"Token":"xsts","DisplayClaims":{"xui":[{"uhs":"uhs1"}]}}""", headers = json)
                "https://api.minecraftservices.com/authentication/login_with_xbox" ->
                    respond("""{"access_token":"mc","expires_in":86400}""", headers = json)
                "https://api.minecraftservices.com/entitlements/mcstore" ->
                    respond(if (owned) """{"items":[{"name":"game_minecraft"},{"name":"product_minecraft"}]}""" else """{"items":[]}""", headers = json)
                "https://api.minecraftservices.com/minecraft/profile" ->
                    respond("""{"id":"uuid1","name":"Steve","skins":[{"url":"https://textures.minecraft.net/texture/x","state":"ACTIVE"}]}""", headers = json)
                else -> error("unexpected ${req.url}")
            }
        }
        return HttpClient(engine) { launcherDefaults() }
    }

    @Test fun fullChain() = runTest {
        var identity = ""
        val http = client(owned = true) { req ->
            if (req.url.encodedPath.endsWith("login_with_xbox")) identity = (req.body as TextContent).text
        }
        val auth = MicrosoftAuth(http, "client-id")
        val code = auth.requestDeviceCode()
        assertEquals("ABCD-EFGH", code.userCode)
        val acc = auth.completeDeviceCode(code.copy(interval = 0))
        assertEquals("Steve", acc.name)
        assertEquals("uuid1", acc.uuid)
        assertEquals("mc", acc.accessToken)
        assertEquals("rt", acc.refreshToken)
        assertTrue("XBL3.0 x=uhs1;xsts" in identity)
    }

    @Test fun compatibilityLogin() = runTest {
        val forms = mutableListOf<String>()
        var xbl = ""
        val http = client(owned = true) { req ->
            val body = req.body
            if (body is io.ktor.http.content.TextContent) { if (req.url.host == "user.auth.xboxlive.com") xbl = body.text }
            else if (body is io.ktor.client.request.forms.FormDataContent) forms += req.url.toString() + "?" + body.formData.formUrlEncode()
        }
        val auth = MicrosoftAuth(http, "", io.github.m3e.launcher.api.AuthMethod.COMPAT)
        val acc = auth.completeDeviceCode(auth.requestDeviceCode().copy(interval = 0))
        assertEquals("COMPAT", acc.authMethod)
        assertTrue(forms.first().startsWith("https://login.live.com/oauth20_connect.srf?"), forms.toString())
        assertTrue("client_id=00000000441cc96b" in forms.first())
        assertTrue("response_type=device_code" in forms.first())
        assertTrue(Regex("\"RpsTicket\":\\s*\"t=ms\"").containsMatchIn(xbl), xbl)
    }

    @Test fun refusesWithoutOwnership() = runTest {
        val auth = MicrosoftAuth(client(owned = false), "client-id")
        val code = auth.requestDeviceCode()
        val e = assertFailsWith<ApiException> { auth.completeDeviceCode(code) }
        assertTrue("所有していません" in e.message!!)
    }

    @Test fun requiresClientId() = runTest {
        assertFailsWith<ApiException> { MicrosoftAuth(client(owned = true), "").requestDeviceCode() }
    }
}
