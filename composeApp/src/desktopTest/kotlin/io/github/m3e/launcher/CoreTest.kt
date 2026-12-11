package io.github.m3e.launcher

import io.github.m3e.launcher.api.CurseForgeApi
import io.github.m3e.launcher.api.LoaderMeta
import io.github.m3e.launcher.core.Importer
import io.github.m3e.launcher.core.Maven
import io.github.m3e.launcher.core.ModpackManager
import io.github.m3e.launcher.core.Platform
import io.github.m3e.launcher.core.Rules
import io.github.m3e.launcher.core.flattenArgs
import io.github.m3e.launcher.core.mergeVersionJson
import io.github.m3e.launcher.core.resolveLibraries
import io.github.m3e.launcher.model.AppJson
import io.github.m3e.launcher.model.LoaderType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoreTest {
    private fun obj(s: String) = AppJson.parseToJsonElement(s) as JsonObject

    @Test fun mavenPath() {
        assertEquals("org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3.jar", Maven.path("org.lwjgl:lwjgl:3.3.3"))
        assertEquals("org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3-natives-linux.jar", Maven.path("org.lwjgl:lwjgl:3.3.3:natives-linux"))
        assertEquals("a/b/c/1/c-1.zip", Maven.path("a.b:c:1@zip"))
        assertEquals("org.lwjgl:lwjgl:natives-linux", Maven.key("org.lwjgl:lwjgl:3.3.3:natives-linux"))
    }

    @Test fun rules() {
        val os = Platform.os.mojang
        assertTrue(Rules.allows(null))
        assertTrue(Rules.allows(obj("""{"r":[{"action":"allow","os":{"name":"$os"}}]}""")["r"]!!.jsonArray))
        assertFalse(Rules.allows(obj("""{"r":[{"action":"allow"},{"action":"disallow","os":{"name":"$os"}}]}""")["r"]!!.jsonArray))
        assertFalse(Rules.allows(obj("""{"r":[{"action":"allow","features":{"is_demo_user":true}}]}""")["r"]!!.jsonArray))
        assertTrue(Rules.allows(obj("""{"r":[{"action":"allow","features":{"has_custom_resolution":true}}]}""")["r"]!!.jsonArray))
    }

    @Test fun flattenArguments() {
        val args = obj("""{"a":["--username","${'$'}{auth_player_name}",{"rules":[{"action":"allow","features":{"is_demo_user":true}}],"value":"--demo"},
            {"rules":[{"action":"allow","features":{"has_custom_resolution":true}}],"value":["--width","${'$'}{resolution_width}"]}]}""")["a"]!!.jsonArray
        assertEquals(listOf("--username", "\${auth_player_name}", "--width", "\${resolution_width}"), flattenArgs(args))
    }

    @Test fun mergeInheritsFrom() {
        val parent = obj("""{"id":"1.20.1","mainClass":"net.minecraft.client.main.Main","libraries":[{"name":"org.ow2.asm:asm:9.3"},{"name":"com.mojang:brigadier:1.1.8"}],
            "arguments":{"game":["--a"],"jvm":["-Dx"]},"assetIndex":{"id":"5"}}""")
        val child = obj("""{"id":"fabric-loader-0.15.0-1.20.1","inheritsFrom":"1.20.1","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient",
            "libraries":[{"name":"org.ow2.asm:asm:9.6","url":"https://maven.fabricmc.net/"}],"arguments":{"game":[],"jvm":["-Dfabric"]}}""")
        val m = mergeVersionJson(parent, child)
        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", m["mainClass"]!!.jsonPrimitive.content)
        assertEquals("1.20.1", m["jar"]!!.jsonPrimitive.content)
        val libs = m["libraries"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("org.ow2.asm:asm:9.6", "com.mojang:brigadier:1.1.8"), libs)
        assertEquals(listOf("-Dx", "-Dfabric"), (m["arguments"]!!.jsonObject["jvm"] as JsonArray).map { it.jsonPrimitive.content })
        assertFalse("inheritsFrom" in m)
    }

    @Test fun librariesResolveUrlsAndNatives() {
        val os = Platform.os.mojang
        val json = obj("""{"libraries":[
            {"name":"a:b:1","downloads":{"artifact":{"path":"a/b/1/b-1.jar","url":"https://x/a/b/1/b-1.jar","sha1":"00","size":3}}},
            {"name":"net.fabricmc:fabric-loader:0.15.0","url":"https://maven.fabricmc.net/"},
            {"name":"org.lwjgl.lwjgl:lwjgl-platform:2.9.4","natives":{"$os":"natives-$os"},"downloads":{"classifiers":{"natives-$os":{"path":"p/n.jar","url":"https://x/p/n.jar","sha1":"11"}}}},
            {"name":"skip:me:1","rules":[{"action":"disallow","os":{"name":"$os"}}]}
        ]}""")
        val libs = resolveLibraries(json, File("/lib"))
        assertEquals(3, libs.size)
        assertEquals("https://maven.fabricmc.net/net/fabricmc/fabric-loader/0.15.0/fabric-loader-0.15.0.jar", libs[1].task!!.url)
        assertTrue(libs[2].isNative); assertFalse(libs[2].onClasspath)
    }

    @Test fun curseForgeFingerprint() {
        // Whitespace (9, 10, 13, 32) must be ignored.
        val a = CurseForgeApi.fingerprint("hello world\n".toByteArray())
        val b = CurseForgeApi.fingerprint("helloworld".toByteArray())
        assertEquals(a, b)
        assertTrue(a in 0..0xFFFFFFFFL)
        // Known MurmurHash2 (seed 1) value for an empty input: h = 1 ^ 0 -> mixed
        assertEquals(1540447798L, CurseForgeApi.fingerprint(ByteArray(0)))
    }

    @Test fun neoForgeMapping() {
        assertEquals("1.21.1", LoaderMeta.neoForgeMcVersion("21.1.77"))
        assertEquals("1.21", LoaderMeta.neoForgeMcVersion("21.0.10-beta"))
        assertEquals("1.20.4", LoaderMeta.neoForgeMcVersion("20.4.237"))
    }

    @Test fun loaderParsing() {
        assertEquals(LoaderType.FORGE to "47.2.0", ModpackManager.parseCfLoader("forge-47.2.0", "1.20.1"))
        assertEquals(LoaderType.NEOFORGE to "21.1.77", ModpackManager.parseCfLoader("neoforge-21.1.77", "1.21.1"))
        assertEquals(LoaderType.FABRIC to "0.15.11", ModpackManager.parseCfLoader("fabric-0.15.11", "1.20.1"))
        assertEquals(LoaderType.FABRIC to "0.15.11", Importer.detectLoaderFromVersionId("fabric-loader-0.15.11-1.20.1"))
        assertEquals(LoaderType.FORGE to "47.2.0", Importer.detectLoaderFromVersionId("1.20.1-forge-47.2.0"))
        assertEquals(LoaderType.NEOFORGE to "21.1.77", Importer.detectLoaderFromVersionId("neoforge-21.1.77"))
    }
}

class VersionPickerTest {
    private fun f(id: String, games: List<String>, channel: String = "release") =
        io.github.m3e.launcher.api.ProjectFile("modrinth", "p", id, id, "$id.jar", "u", null, games, listOf("fabric"), emptyList(), channel = channel)

    @Test fun picksNewestStableForExactVersion() {
        // Same shape as Fabric API's list: an rc build first, then stable builds (newest first).
        val list = listOf(f("rc", listOf("26.4.1-rc-1", "26.4")), f("new", listOf("26.4")), f("old", listOf("26.4")))
        val P = io.github.m3e.launcher.api.VersionPicker
        assertEquals("new", P.recommended(list, "26.4")!!.versionId)
        assertTrue(P.isTestBuild(list[0])); assertFalse(P.isTestBuild(list[1]))
    }

    @Test fun skipsBetaAndFallsBack() {
        val P = io.github.m3e.launcher.api.VersionPicker
        assertEquals("rel", P.recommended(listOf(f("beta", listOf("1.21.1"), "beta"), f("rel", listOf("1.21.1"))), "1.21.1")!!.versionId)
        assertEquals("only", P.recommended(listOf(f("only", listOf("1.21"), "alpha")), "1.21.1")!!.versionId)
        assertTrue(P.isTestBuild(f("snap", listOf("25w14a"))))
        assertEquals(null, P.recommended(emptyList(), "1.21.1"))
    }
}
