package io.github.m3e.launcher

import io.github.m3e.launcher.core.FileSecretStore
import io.github.m3e.launcher.core.SecretStore
import io.github.m3e.launcher.core.Storage
import io.github.m3e.launcher.core.Updater
import io.github.m3e.launcher.i18n.I18n
import io.github.m3e.launcher.i18n.tr
import io.github.m3e.launcher.model.Account
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeaturesTest {
    private val tmp = Files.createTempDirectory("m3e-f").toFile()

    /** In-memory stand-in for the OS keychain. */
    private class MemoryStore : SecretStore {
        val map = mutableMapOf<String, String>()
        override val name = "memory"
        override fun get(account: String) = map[account]
        override fun put(account: String, secret: String) { map[account] = secret }
        override fun delete(account: String) { map.remove(account) }
    }

    @AfterTest fun reset() { I18n.language = "ja" }

    @Test fun tokensLiveInSecretStoreNotInJson() {
        val store = MemoryStore()
        val storage = Storage(File(tmp, "a"), store)
        storage.saveAccounts(listOf(Account("u1", "Steve", "refresh-secret", "access-secret", 123)))
        val json = File(storage.root, "accounts.json").readText()
        assertFalse("refresh-secret" in json); assertFalse("access-secret" in json)
        assertTrue("refresh-secret" in store.map["u1"]!!)
        val loaded = Storage(File(tmp, "a"), store).loadAccounts().single()
        assertEquals("refresh-secret", loaded.refreshToken); assertEquals("access-secret", loaded.accessToken); assertEquals(123, loaded.accessTokenExpiresAt)

        storage.saveAccounts(emptyList())
        assertNull(store.map["u1"])
    }

    @Test fun oldAccountsFileIsMigrated() {
        val root = File(tmp, "b").apply { mkdirs() }
        File(root, "accounts.json").writeText("""[{"uuid":"u2","name":"Alex","refreshToken":"old-rt"}]""")
        val store = MemoryStore()
        val a = Storage(root, store).loadAccounts().single()
        assertEquals("old-rt", a.refreshToken)
        assertFalse("old-rt" in File(root, "accounts.json").readText())
        assertTrue("old-rt" in store.map["u2"]!!)
    }

    @Test fun fileStoreRoundTrip() {
        val s = FileSecretStore(File(tmp, "secrets"))
        s.put("x", "secret"); assertEquals("secret", s.get("x")); s.delete("x"); assertNull(s.get("x"))
    }

    @Test fun versionComparison() {
        assertTrue(Updater.compareVersions("1.0.1", "1.0.0") > 0)
        assertTrue(Updater.compareVersions("1.10.0", "1.9.9") > 0)
        assertEquals(0, Updater.compareVersions("1.0", "1.0.0"))
        assertTrue(Updater.compareVersions("1.0.0", "1.0.0-dev") > 0)
        assertTrue(Updater.compareVersions("0.0.0-dev", "1.0.0") < 0)
    }

    @Test fun translation() {
        I18n.language = "ja"
        assertEquals("おかえりなさい、Steve", tr("おかえりなさい、{0}", "Steve"))
        I18n.language = "en"
        assertEquals("Welcome back, Steve", tr("おかえりなさい、{0}", "Steve"))
        assertEquals("未翻訳", tr("未翻訳")) // falls back to Japanese
    }

    /** Every tr("…") key in the sources must have an English entry. */
    @Test fun englishCoversAllKeys() {
        val root = File("src").takeIf { it.isDirectory }?.let { File("..") } ?: File(".")
        val keys = listOf(File(root, "composeApp/src"), File(root, "shared/src")).asSequence().flatMap { it.walkTopDown() }.filter { it.extension == "kt" && "Test" !in it.path }
            .flatMap { Regex("""tr\("((?:[^"\\]|\\.)*)"""").findAll(it.readText()).map { m -> m.groupValues[1] } }
            .filter { Regex("[\\u3040-\\u30ff\\u4e00-\\u9fff]").containsMatchIn(it) }.toSet()
        assertTrue(keys.size > 150, "only found ${keys.size} keys")
        I18n.language = "en"
        val missing = keys.filter { k -> tr(k.replace("\\\"", "\"")) == k.replace("\\\"", "\"") }
        assertTrue(missing.isEmpty(), "missing English: $missing")
    }
}
