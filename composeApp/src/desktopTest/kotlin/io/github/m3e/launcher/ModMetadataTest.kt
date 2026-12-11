package io.github.m3e.launcher

import io.github.m3e.launcher.core.ModMetadata
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class ModMetadataTest {
    private val dir = Files.createTempDirectory("m3e-mods").toFile()

    private fun jarBytes(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bo ->
        ZipOutputStream(bo).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun jar(name: String, vararg entries: Pair<String, ByteArray>) = File(dir, name).writeBytes(jarBytes(*entries))

    @Test fun fabricMissingAndNestedProvides() {
        val apiModule = jarBytes("fabric.mod.json" to """{"id":"fabric-api-base"}""".toByteArray())
        jar("api.jar", "fabric.mod.json" to """{"id":"fabric-api","name":"Fabric API"}""".toByteArray(), "META-INF/jars/base.jar" to apiModule)
        jar("a.jar", "fabric.mod.json" to """{"id":"a","name":"A","depends":{"fabricloader":">=0.15","minecraft":"1.21","fabric-api-base":"*","sodium":"*"}}""".toByteArray())
        val missing = ModMetadata.missing(dir)
        assertEquals(listOf("sodium"), missing.map { it.modId })
        assertEquals(listOf("A"), missing.single().requiredBy)
    }

    @Test fun forgeToml() {
        val toml = """
            modLoader="javafml"
            [[mods]]
            modId="create"
            displayName="Create"
            [[dependencies.create]]
                modId="forge"
                mandatory=true
            [[dependencies.create]]
                modId="flywheel"
                mandatory=true
            [[dependencies.create]]
                modId="jei"
                mandatory=false
        """.trimIndent()
        jar("create.jar", "META-INF/mods.toml" to toml.toByteArray())
        assertEquals(listOf("flywheel"), ModMetadata.missing(dir).map { it.modId })
    }
}
