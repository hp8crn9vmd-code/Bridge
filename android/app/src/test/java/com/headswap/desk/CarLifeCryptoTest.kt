package com.headswap.desk

import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeCryptoTest {
    @Test
    fun negotiatesWithTheHeadUnitAndKeepsHandshakeFramesReadable() {
        val session = CarLifeCrypto()
        val payload = Msgs.protocolVersion(2, 0)
        assertArrayEquals(Wire.cmdInner(Msg.HU_PROTOCOL_VERSION, payload), session.command(Msg.HU_PROTOCOL_VERSION, payload))
        assertFalse(session.enableOutgoing { error("No key yet") })
        assertTrue(session.beginNegotiation())
        assertFalse(session.beginNegotiation())
        assertNull(session.aesKeyRequest("invalid"))
        val key = exchangeKey(session)
        val otherSide = peerCipher(Cipher.ENCRYPT_MODE, key)
        val encrypted = Wire.cmdInner(Msg.HU_PROTOCOL_VERSION, otherSide.doFinal(payload))
        assertArrayEquals(payload, session.decodeCommand(encrypted)!!.body)
        assertEquals(Msg.HU_PROTOCOL_VERSION, session.decodeCommand(encrypted)!!.type)
        assertTrue(session.decodeCommand(encrypted.copyOf(encrypted.size - 1))!!.truncated)

        var ready: ByteArray? = null
        assertTrue(session.enableOutgoing {
            assertFalse(session.active)
            ready = session.command(Msg.MD_ENCRYPT_READY, null)
        })
        assertArrayEquals(Wire.cmdInner(Msg.MD_ENCRYPT_READY, null), ready)
        assertFalse(session.enableOutgoing { error("Duplicate acknowledgement") })

        val packet = Wire.parseCmd(session.command(Msg.VIDEO_ENCODER_INIT_DONE, payload))!!
        assertEquals(16, packet.declaredLen)
        assertArrayEquals(payload, peerCipher(Cipher.DECRYPT_MODE, key).doFinal(packet.body))
        session.reset()
        assertFalse(session.active)
        assertFalse(session.negotiating)
        assertFalse(session.hasPendingKey)
        assertArrayEquals(payload, Wire.parseCmd(session.command(Msg.VIDEO_ENCODER_INIT_DONE, payload))!!.body)
    }

    @Test
    fun encryptedMediaSurvivesUsbFragmentationAndPreservesClearHeaders() {
        val session = CarLifeCrypto()
        val key = exchangeKey(session)
        assertTrue(session.enableOutgoing { })
        val payload = ByteArray(16_384) { it.toByte() }
        val packet = session.stream(Msg.VIDEO_DATA, 0x11223344, payload, encrypt = true)
        val outer = Wire.writeSequence(Ch.VIDEO, packet).fold(ByteArray(0)) { acc, part -> acc + part }
        val assembler = InnerAssembler()
        val parser = FrameParser()
        val received = ArrayList<DataMsg>()

        for (offset in outer.indices step 29) {
            parser.feed(outer, offset, minOf(29, outer.size - offset)) { channel, body ->
                assembler.feed(channel, body) { actualChannel, inner ->
                    assertEquals(Ch.VIDEO, actualChannel)
                    received += Wire.parseData(inner)!!
                }
            }
        }
        val video = received.single()
        assertEquals(0, parser.pending())
        assertEquals(0, assembler.waiting())
        assertEquals(Msg.VIDEO_DATA, video.type)
        assertEquals(0x11223344, video.time)
        assertEquals(payload.size + 16, video.declaredLen)
        assertArrayEquals(payload, peerCipher(Cipher.DECRYPT_MODE, key).doFinal(video.data))
        assertArrayEquals(
            Wire.dataInner(Msg.VIDEO_HEARTBEAT, 7, null),
            session.stream(Msg.VIDEO_HEARTBEAT, 7, ByteArray(0), encrypt = true),
        )
        assertArrayEquals(
            Wire.dataInner(Msg.MEDIA_INIT, 0, payload),
            session.stream(Msg.MEDIA_INIT, 0, payload, encrypt = false),
        )
    }

    private fun exchangeKey(session: CarLifeCrypto): SecretKey {
        val peer = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val publicKey = Base64.getEncoder().encodeToString(peer.public.encoded)
        val request = checkNotNull(session.aesKeyRequest(publicKey))
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, peer.private) }
        session.armIncoming()
        val key = rsa.doFinal(Base64.getDecoder().decode(request))
        assertEquals(16, key.size)
        return SecretKeySpec(key, "AES")
    }

    private fun peerCipher(mode: Int, key: SecretKey): Cipher =
        Cipher.getInstance("AES/ECB/PKCS5Padding").apply { init(mode, key) }
}
