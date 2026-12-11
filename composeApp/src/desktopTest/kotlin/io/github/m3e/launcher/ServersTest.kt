package io.github.m3e.launcher

import io.github.m3e.launcher.core.ServerEntry
import io.github.m3e.launcher.core.ServerPing
import io.github.m3e.launcher.core.ServersDat
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

class ServersTest {
    @Test fun serversDatRoundTrip() {
        val dir = Files.createTempDirectory("m3e-srv").toFile()
        ServersDat.write(dir, listOf(ServerEntry("A", "a.example.com"), ServerEntry("B", "b.example.com:25570", acceptTextures = 1)))
        val back = ServersDat.read(dir)
        assertEquals(listOf("a.example.com", "b.example.com:25570"), back.map { it.ip })
        assertEquals(1, back[1].acceptTextures)
    }

    @Test fun pingFakeServer() {
        val ss = ServerSocket(0)
        val json = """{"version":{"name":"1.21.1","protocol":767},"players":{"max":20,"online":3},"description":{"text":"§aHello","extra":[{"text":" world"}]}}"""
        thread {
            ss.accept().use { s ->
                val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
                fun readVar(): Int { var r = 0; var n = 0; while (true) { val b = i.readByte().toInt(); r = r or ((b and 0x7F) shl (7 * n++)); if (b and 0x80 == 0) return r } }
                fun var_(v: Int, out: ByteArrayOutputStream) { var x = v; while (true) { if (x and 0x7F.inv() == 0) { out.write(x); return }; out.write((x and 0x7F) or 0x80); x = x ushr 7 } }
                repeat(2) { i.readFully(ByteArray(readVar())) } // handshake, status request
                val body = ByteArrayOutputStream().apply { var_(0, this); val b = json.toByteArray(); var_(b.size, this); write(b) }.toByteArray()
                val pkt = ByteArrayOutputStream().apply { var_(body.size, this); write(body) }.toByteArray()
                o.write(pkt); o.flush()
                val ping = ByteArray(readVar()).also(i::readFully)
                o.write(ByteArrayOutputStream().apply { var_(ping.size, this); write(ping) }.toByteArray()); o.flush()
            }
        }
        val st = ServerPing.ping("127.0.0.1:${ss.localPort}")
        assertEquals("Hello world", st.motd); assertEquals(3, st.online); assertEquals(20, st.max); assertEquals("1.21.1", st.version)
        ss.close()
    }
}
