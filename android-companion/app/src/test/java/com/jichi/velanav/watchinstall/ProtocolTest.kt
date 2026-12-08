package com.jichi.velanav.watchinstall

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProtocolTest {

    @Test
    fun ccmMatchesIndependentOpenSslVectors() {
        val key = Crypto.unhex("000102030405060708090a0b0c0d0e0f")
        val nonce = Crypto.unhex("101112130000000001000000")
        val sizes = intArrayOf(0, 1, 15, 16, 17, 64)
        val vectors = arrayOf(
            "2429abc5",
            "0b6fbd2c4c",
            "0bcd9334b3d8dece4429d46a2b7ebacd90b0b9",
            "0bcd9334b3d8dece4429d46a2b7eba0a1cf82bb9",
            "0bcd9334b3d8dece4429d46a2b7eba0a532ccab43e",
            "0bcd9334b3d8dece4429d46a2b7eba0a53864d7bd3bc77eecca041448e41112d6fd0da47f1cb9a9fbe522f4a4c1598b0ad79d930ce88cdce6b78899660c28c53e45454bf"
        )
        for (n in sizes.indices) {
            val plain = ByteArray(sizes[n]) { it.toByte() }
            assertEquals(vectors[n], Crypto.hex(Crypto.seal(key, nonce, plain)))
            assertArrayEquals(plain, Crypto.open(key, nonce, Crypto.unhex(vectors[n])))
        }
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val key = ByteArray(16)
        val nonce = ByteArray(12)
        val sealed = Crypto.seal(key, nonce, ByteArray(19))
        sealed[4] = (sealed[4].toInt() xor 1).toByte()
        assertThrows(java.security.GeneralSecurityException::class.java) {
            Crypto.open(key, nonce, sealed)
        }
    }

    @Test
    fun hkdfMatchesIndependentOpenSslVector() {
        val key = Crypto.unhex("000102030405060708090a0b0c0d0e0f")
        assertEquals(
            "097214e94de2ff784915ebac006a940eecf7a9c50b10bb976e3331d9728ef9cddc98ce32701aba0b8f7655a756dc8c1b129267ba5640e1099f34f7e808451b46",
            Crypto.hex(Crypto.derive(key, key, Crypto.unhex("101112131415161718191a1b1c1d1e1f")))
        )
    }

    @Test
    fun frameHandlesFragmentedInputAndNoise() {
        val frame = SppFrame(1, 128, 2, 255, 2, byteArrayOf(0, 1, 239.toByte(), 4))
        val input = Crypto.concat(byteArrayOf(0, 1, 0xba.toByte()), frame.encode())
        val stream = object : ByteArrayInputStream(input) {
            override fun read(out: ByteArray, off: Int, len: Int): Int =
                super.read(out, off, minOf(1, len))
        }
        val parsed = SppFrame.read(stream)
        assertEquals(frame.channel, parsed.channel)
        assertEquals(frame.flags, parsed.flags)
        assertEquals(frame.opcode, parsed.opcode)
        assertEquals(frame.serial, parsed.serial)
        assertEquals(frame.dataType, parsed.dataType)
        assertArrayEquals(frame.payload, parsed.payload)
    }

    @Test
    fun frameRejectsBadTailAndTruncation() {
        val data = SppFrame(1, 128, 2, 0, 2, ByteArray(3)).encode()
        data[data.size - 1] = 0
        assertThrows(IOException::class.java) {
            SppFrame.read(ByteArrayInputStream(data))
        }
        assertThrows(IOException::class.java) {
            SppFrame.read(ByteArrayInputStream(data.copyOf(12)))
        }
    }

    @Test
    fun protoPreservesZeroAndRepeatedFields() {
        val parsed = Proto.parse(
            Proto.Writer().number(1, 0).text(22, "中国象棋").number(1, 2).build()
        )
        assertTrue(parsed.has(1))
        assertEquals(0L, parsed.number(1, -1))
        assertEquals("中国象棋", parsed.text(22, ""))
        assertEquals(3, parsed.fields.size)
    }

    @Test
    fun protoRejectsTruncationAndOverflow() {
        assertThrows(IOException::class.java) { Proto.parse(byteArrayOf(10, 127, 0)) }
        assertThrows(IOException::class.java) {
            Proto.parse(Crypto.unhex("08ffffffffffffffffffff02"))
        }
        assertThrows(IOException::class.java) { Proto.parse(byteArrayOf(0)) }
    }

    @Test
    fun listRetainsDeviceFingerprintAndName() {
        val info = Proto.Writer()
            .text(1, "com.example.chess")
            .text(5, "象棋")
            .bytes(2, byteArrayOf(5, 6))
            .build()
        val list = Proto.Writer().bytes(1, info).build()
        val response = AppProtocol.command(20, 0, 22, Proto.Writer().bytes(1, list).build())
        val apps = AppProtocol.parseList(Proto.parse(response))
        assertEquals(1, apps.size)
        assertEquals("象棋", apps[0].name)
        assertArrayEquals(byteArrayOf(5, 6), apps[0].fingerprint)
        assertEquals(-1L, apps[0].reported3)
    }

    @Test
    fun malformedListIsNotReportedAsEmpty() {
        assertThrows(IOException::class.java) {
            AppProtocol.parseList(Proto.parse(AppProtocol.list()))
        }
    }

    @Test
    fun massTransferCrcCoversHeaderAndEntireRpk() {
        val rpk = ByteArray(9023) { it.toByte() }
        val chunks = AppProtocol.massChunks(rpk, 1024)
        val joined = ByteArrayOutputStream()
        for (i in chunks.indices) {
            val part = ByteBuffer.wrap(chunks[i]).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(chunks.size, part.getShort().toInt() and 65535)
            assertEquals(i + 1, part.getShort().toInt() and 65535)
            joined.write(chunks[i], 4, chunks[i].size - 4)
        }
        val payload = joined.toByteArray()
        assertEquals(0, payload[0].toInt())
        assertEquals(64, payload[1].toInt())
        assertArrayEquals(rpk, payload.copyOfRange(22, payload.size - 4))
        val crc = CRC32()
        crc.update(payload, 0, payload.size - 4)
        assertEquals(
            crc.value,
            ByteBuffer.wrap(payload, payload.size - 4, 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .getInt().toLong() and 0xffffffffL
        )
    }

    @Test
    fun destructiveOperationsRequireDeviceFingerprint() {
        val unverified = QuickApp("com.example.chess", "chess", ByteArray(0), -1, -1)
        assertThrows(IllegalArgumentException::class.java) {
            AppProtocol.delete(unverified)
        }
    }

    @Test
    fun requestBytesMatchDocumentedWireFields() {
        assertEquals("08141000", Crypto.hex(AppProtocol.list()))
        val prepare = Proto.parse(AppProtocol.prepareInstall("com.example.chess", 7, 1234))
        val info = prepare.message(22).message(2)
        assertEquals(20L, prepare.number(1, 0))
        assertEquals(1L, prepare.number(2, 0))
        assertEquals("com.example.chess", info.text(1, ""))
        assertEquals(7L, info.number(2, 0))
        assertEquals(1234L, info.number(3, 0))
    }

    @Test
    fun rpkReadsManifestAndSignature() {
        val manifest = """{"package":"com.example.demo","name":"Demo","versionCode":3,"versionName":"1.0.2"}"""
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("META-INF/CERT"))
            zip.write(byteArrayOf(1, 2, 3))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("app.js"))
            zip.write("console.log(1)".toByteArray())
            zip.closeEntry()
        }
        val file = RpkFile.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals("com.example.demo", file.packageName)
        assertEquals("Demo", file.name)
        assertEquals("1.0.2", file.versionName)
        assertEquals(3, file.versionCode)
        assertTrue(file.hasSignature)
    }

    @Test
    fun rpkWithoutManifestIsRejected() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("app.js"))
            zip.write("x".toByteArray())
            zip.closeEntry()
        }
        assertThrows(IOException::class.java) {
            RpkFile.read(ByteArrayInputStream(out.toByteArray()))
        }
    }
}
