package app.folio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

class CmsTest {
    private fun res(name: String) = javaClass.classLoader!!.getResourceAsStream("cms/$name")!!.readBytes()
    private val content get() = res("content.bin")

    /** A self-signed certificate, made here the way a certificate is laid out (RFC 5280). */
    private fun selfSigned(kp: KeyPair, cn: String, ec: Boolean): X509Certificate {
        val alg = if (ec) Der.seq(Der.oid("1.2.840.10045.4.3.2")) else Der.seq(Der.oid("1.2.840.113549.1.1.11"), Der.nul())
        val name = Der.seq(Der.set(Der.seq(Der.oid("2.5.4.3"), Der.tlv(0x0C, cn.toByteArray()))))
        val now = System.currentTimeMillis()
        val tbs = Der.seq(
            Der.ctx(0, Der.int(2)), Der.int(BigInteger.valueOf(now)), alg, name,
            Der.seq(Der.utc(now - 60_000), Der.utc(now + 86_400_000L * 365)), name, kp.public.encoded,
        )
        val sig = Signature.getInstance(if (ec) "SHA256withECDSA" else "SHA256withRSA").run { initSign(kp.private); update(tbs); sign() }
        val der = Der.seq(tbs, alg, Der.tlv(0x03, byteArrayOf(0) + sig))
        return CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    }

    @Test fun ourSignaturesCheckOut() {
        for (ec in listOf(false, true)) {
            val kp = KeyPairGenerator.getInstance(if (ec) "EC" else "RSA").apply { initialize(if (ec) 256 else 2048) }.generateKeyPair()
            val cert = selfSigned(kp, "Asha Rao", ec)
            val t = 1_765_000_000_000L
            val cms = Cms.sign(content, kp.private, listOf(cert), t)
            val ok = Cms.verify(content, cms)
            assertTrue(ok.intact); assertNull(ok.problem)
            assertEquals(cert, ok.signer)
            assertEquals(t / 1000, ok.timeMs!! / 1000)
            assertEquals("Asha Rao", Cms.nameOf(cert))
            // one changed byte breaks it
            val changed = content.copyOf().also { it[3] = (it[3] + 1).toByte() }
            assertFalse(Cms.verify(changed, cms).intact)
            // a PDF pads the signature with zeros; they are ignored
            assertTrue(Cms.verify(content, cms + ByteArray(500)).intact)
            if (!ec) File("build/cms-check").apply { mkdirs() }.let { d ->
                File(d, "ours.p7s").writeBytes(cms); File(d, "ours.pem").writeText(
                    "-----BEGIN CERTIFICATE-----\n" + java.util.Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(cert.encoded) + "\n-----END CERTIFICATE-----\n",
                )
            }
        }
    }

    @Test fun opensslSignaturesCheckOut() {
        for (f in listOf("rsa.p7s", "rsa-ber.p7s", "ec.p7s")) {
            val r = Cms.verify(content, res(f))
            assertTrue(f, r.intact)
            assertEquals(f, if (f.startsWith("ec")) "EC Signer" else "Test Signer", Cms.nameOf(r.signer!!))
            assertFalse(f, Cms.verify(content + byteArrayOf(1), res(f)).intact)
        }
    }

    @Test fun rubbishIsReportedNotThrown() {
        val r = Cms.verify(content, byteArrayOf(0x30, 0x03, 0x02, 0x01))
        assertFalse(r.intact); assertTrue(r.problem != null)
        assertFalse(Cms.verify(content, ByteArray(10)).intact)
    }

    @Test fun derRoundTrips() {
        val oid = "1.2.840.113549.1.9.16.2.47"
        assertEquals(oid, Der.read(Der.oid(oid)).oid)
        val big = ByteArray(70_000) { it.toByte() }
        assertArrayEquals(big, Der.read(Der.octets(big)).octets)
        // SET OF members come out sorted
        val s = Der.read(Der.set(Der.int(5), Der.int(2)))
        assertEquals(listOf(2, 5), s.kids.map { it.int.toInt() })
    }
}
