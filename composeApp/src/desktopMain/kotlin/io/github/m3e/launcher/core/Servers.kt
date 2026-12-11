package io.github.m3e.launcher.core

import io.github.m3e.launcher.model.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** An entry of the in-game multiplayer list (servers.dat). */
data class ServerEntry(val name: String, val ip: String, val acceptTextures: Int? = null, val icon: String? = null)

/** Minimal NBT reading and writing: enough for servers.dat (uncompressed, root compound with a "servers" list). */
object Nbt {
    sealed interface Tag
    data class Compound(val map: LinkedHashMap<String, Tag> = LinkedHashMap()) : Tag
    data class ListTag(val type: Int, val items: MutableList<Tag>) : Tag
    data class Str(val v: String) : Tag
    data class Num(val type: Int, val v: Number) : Tag
    data class Bytes(val type: Int, val raw: ByteArray) : Tag

    fun read(bytes: ByteArray): Compound {
        val inp = DataInputStream(bytes.inputStream())
        require(inp.readByte().toInt() == 10) { "not an NBT compound" }
        inp.readUTF()
        return readPayload(inp, 10) as Compound
    }

    private fun readPayload(i: DataInputStream, type: Int): Tag = when (type) {
        1 -> Num(1, i.readByte()); 2 -> Num(2, i.readShort()); 3 -> Num(3, i.readInt()); 4 -> Num(4, i.readLong())
        5 -> Num(5, i.readFloat()); 6 -> Num(6, i.readDouble())
        7 -> Bytes(7, ByteArray(i.readInt()).also(i::readFully))
        8 -> Str(i.readUTF())
        9 -> { val t = i.readByte().toInt(); val n = i.readInt(); ListTag(t, MutableList(n) { readPayload(i, t) }) }
        10 -> Compound().also { c -> while (true) { val t = i.readByte().toInt(); if (t == 0) break; c.map[i.readUTF()] = readPayload(i, t) } }
        11 -> { val n = i.readInt(); val o = ByteArrayOutputStream(); DataOutputStream(o).apply { repeat(n) { writeInt(i.readInt()) } }; Bytes(11, o.toByteArray()) }
        12 -> { val n = i.readInt(); val o = ByteArrayOutputStream(); DataOutputStream(o).apply { repeat(n) { writeLong(i.readLong()) } }; Bytes(12, o.toByteArray()) }
        else -> error("bad NBT tag $type")
    }

    fun write(root: Compound): ByteArray {
        val bo = ByteArrayOutputStream()
        DataOutputStream(bo).use { o -> o.writeByte(10); o.writeUTF(""); writePayload(o, root) }
        return bo.toByteArray()
    }

    private fun typeOf(t: Tag) = when (t) { is Compound -> 10; is ListTag -> 9; is Str -> 8; is Num -> t.type; is Bytes -> t.type }

    private fun writePayload(o: DataOutputStream, t: Tag) {
        when (t) {
            is Num -> when (t.type) { 1 -> o.writeByte(t.v.toInt()); 2 -> o.writeShort(t.v.toInt()); 3 -> o.writeInt(t.v.toInt()); 4 -> o.writeLong(t.v.toLong()); 5 -> o.writeFloat(t.v.toFloat()); else -> o.writeDouble(t.v.toDouble()) }
            is Str -> o.writeUTF(t.v)
            is Bytes -> when (t.type) { 7 -> { o.writeInt(t.raw.size); o.write(t.raw) }; 11 -> { o.writeInt(t.raw.size / 4); o.write(t.raw) }; else -> { o.writeInt(t.raw.size / 8); o.write(t.raw) } }
            is ListTag -> { o.writeByte(if (t.items.isEmpty()) 0 else t.type); o.writeInt(t.items.size); t.items.forEach { writePayload(o, it) } }
            is Compound -> { t.map.forEach { (k, v) -> o.writeByte(typeOf(v)); o.writeUTF(k); writePayload(o, v) }; o.writeByte(0) }
        }
    }
}

object ServersDat {
    fun read(gameDir: File): List<ServerEntry> {
        val f = File(gameDir, "servers.dat")
        if (!f.isFile) return emptyList()
        val root = runCatching { Nbt.read(f.readBytes()) }.getOrNull() ?: return emptyList()
        val list = root.map["servers"] as? Nbt.ListTag ?: return emptyList()
        return list.items.mapNotNull { t ->
            val c = (t as? Nbt.Compound)?.map ?: return@mapNotNull null
            ServerEntry((c["name"] as? Nbt.Str)?.v ?: "Minecraft Server", (c["ip"] as? Nbt.Str)?.v ?: return@mapNotNull null,
                ((c["acceptTextures"] as? Nbt.Num)?.v)?.toInt(), (c["icon"] as? Nbt.Str)?.v)
        }
    }

    /** Rewrites the list, keeping fields we do not know about for servers that stay. */
    fun write(gameDir: File, servers: List<ServerEntry>) {
        val f = File(gameDir, "servers.dat")
        val old = runCatching { (Nbt.read(f.readBytes()).map["servers"] as Nbt.ListTag).items.map { it as Nbt.Compound } }.getOrDefault(emptyList())
        val items = servers.map { s ->
            val base = old.firstOrNull { (it.map["ip"] as? Nbt.Str)?.v == s.ip }?.map?.let { LinkedHashMap(it) } ?: LinkedHashMap()
            base["name"] = Nbt.Str(s.name); base["ip"] = Nbt.Str(s.ip)
            s.icon?.let { base["icon"] = Nbt.Str(it) } ?: base.remove("icon")
            s.acceptTextures?.let { base["acceptTextures"] = Nbt.Num(1, it.toByte()) }
            Nbt.Compound(base) as Nbt.Tag
        }.toMutableList()
        f.parentFile.mkdirs()
        val tmp = File(f.parentFile, "servers.dat.tmp")
        tmp.writeBytes(Nbt.write(Nbt.Compound(linkedMapOf("servers" to Nbt.ListTag(10, items)))))
        if (f.exists()) f.copyTo(File(f.parentFile, "servers.dat_old"), overwrite = true)
        tmp.renameTo(f) || run { f.delete(); tmp.renameTo(f) }
    }
}

data class ServerStatus(val motd: String, val online: Int, val max: Int, val version: String, val pingMs: Long, val favicon: String?)

/** Server List Ping (the multiplayer-screen status query), with SRV record lookup. */
object ServerPing {
    fun resolve(address: String): Pair<String, Int> {
        val host = address.substringBefore(':').trim()
        address.substringAfter(':', "").toIntOrNull()?.let { return host to it }
        // _minecraft._tcp SRV record, as the game does
        runCatching {
            val env = java.util.Hashtable<String, String>().apply { put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory") }
            val ctx = javax.naming.directory.InitialDirContext(env)
            val rec = ctx.getAttributes("_minecraft._tcp.$host", arrayOf("SRV")).get("SRV")?.get()?.toString()
            if (rec != null) {
                val parts = rec.split(' ')
                return parts[3].trimEnd('.') to parts[2].toInt()
            }
        }
        return host to 25565
    }

    fun ping(address: String, timeoutMs: Int = 4000): ServerStatus {
        val (host, port) = resolve(address)
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.soTimeout = timeoutMs
            val out = DataOutputStream(s.getOutputStream())
            val inp = DataInputStream(s.getInputStream())
            val hs = ByteArrayOutputStream().apply {
                writeVarInt(0); writeVarInt(-1); writeString(host); write(port shr 8 and 0xFF); write(port and 0xFF); writeVarInt(1)
            }.toByteArray()
            out.writePacket(hs); out.writePacket(byteArrayOf(0)); out.flush()
            inp.readVarInt()
            require(inp.readVarInt() == 0) { "unexpected packet" }
            val json = ByteArray(inp.readVarInt()).also(inp::readFully).decodeToString()
            val start = System.nanoTime()
            out.writePacket(ByteArrayOutputStream().apply { writeVarInt(1); write(ByteArray(8)) }.toByteArray()); out.flush()
            val ping = runCatching { inp.readVarInt(); inp.readVarInt(); inp.readLong(); (System.nanoTime() - start) / 1_000_000 }.getOrDefault(-1)
            return parseStatus(json, ping)
        }
    }

    internal fun parseStatus(json: String, ping: Long): ServerStatus {
        val o = AppJson.parseToJsonElement(json).jsonObject
        val players = o["players"] as? JsonObject
        return ServerStatus(
            motd = chatToText(o["description"]),
            online = (players?.get("online") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
            max = (players?.get("max") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
            version = ((o["version"] as? JsonObject)?.get("name") as? JsonPrimitive)?.content.orEmpty(),
            pingMs = ping,
            favicon = (o["favicon"] as? JsonPrimitive)?.content,
        )
    }

    /** Chat component JSON to plain text (formatting codes removed). */
    fun chatToText(e: kotlinx.serialization.json.JsonElement?): String = when (e) {
        null -> ""
        is JsonPrimitive -> e.content
        is JsonArray -> e.joinToString("") { chatToText(it) }
        is JsonObject -> chatToText(e["text"]) + ((e["extra"] as? JsonArray)?.joinToString("") { chatToText(it) } ?: "")
    }.replace(Regex("§."), "")

    private fun ByteArrayOutputStream.writeVarInt(v: Int) { var x = v; while (true) { if (x and 0x7F.inv() == 0) { write(x); return }; write((x and 0x7F) or 0x80); x = x ushr 7 } }
    private fun ByteArrayOutputStream.writeString(s: String) { val b = s.toByteArray(); writeVarInt(b.size); write(b) }
    private fun DataOutputStream.writePacket(body: ByteArray) { val len = ByteArrayOutputStream().apply { writeVarInt(body.size) }.toByteArray(); write(len); write(body) }
    private fun DataInputStream.readVarInt(): Int { var r = 0; var n = 0; while (true) { val b = readByte().toInt(); r = r or ((b and 0x7F) shl (7 * n)); if (b and 0x80 == 0) return r; if (++n > 5) error("VarInt too big") } }
}
