package app.folio

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECKey

/**
 * The signature inside a signed PDF: a detached CMS SignedData (RFC 5652) over the file's signed bytes,
 * as Acrobat writes for adbe.pkcs7.detached and ETSI.CAdES.detached.
 */
object Cms {
    private const val SIGNED_DATA = "1.2.840.113549.1.7.2"
    private const val DATA = "1.2.840.113549.1.7.1"
    private const val CONTENT_TYPE = "1.2.840.113549.1.9.3"
    private const val MESSAGE_DIGEST = "1.2.840.113549.1.9.4"
    private const val SIGNING_TIME = "1.2.840.113549.1.9.5"
    private const val SIGNING_CERT_V2 = "1.2.840.113549.1.9.16.2.47"
    private const val RSA = "1.2.840.113549.1.1.1"
    private const val EC_KEY = "1.2.840.10045.2.1"
    private const val SHA256 = "2.16.840.1.101.3.4.2.1"

    private val DIGESTS = mapOf(
        "1.3.14.3.2.26" to "SHA-1", SHA256 to "SHA-256", "2.16.840.1.101.3.4.2.2" to "SHA-384",
        "2.16.840.1.101.3.4.2.3" to "SHA-512", "2.16.840.1.101.3.4.2.4" to "SHA-224",
    )
    /** Signature algorithms that name their digest themselves. */
    private val SIG_ALGS = mapOf(
        "1.2.840.113549.1.1.5" to "SHA1withRSA", "1.2.840.113549.1.1.11" to "SHA256withRSA",
        "1.2.840.113549.1.1.12" to "SHA384withRSA", "1.2.840.113549.1.1.13" to "SHA512withRSA",
        "1.2.840.10045.4.1" to "SHA1withECDSA", "1.2.840.10045.4.3.2" to "SHA256withECDSA",
        "1.2.840.10045.4.3.3" to "SHA384withECDSA", "1.2.840.10045.4.3.4" to "SHA512withECDSA",
    )

    /** Signs [content] with [key]; [chain] starts with the key's own certificate. */
    fun sign(content: ByteArray, key: PrivateKey, chain: List<X509Certificate>, timeMs: Long = System.currentTimeMillis()): ByteArray {
        val cert = chain.first()
        val digest = MessageDigest.getInstance("SHA-256").digest(content)
        val certHash = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        val attrs = listOf(
            Der.seq(Der.oid(CONTENT_TYPE), Der.set(Der.oid(DATA))),
            Der.seq(Der.oid(SIGNING_TIME), Der.set(Der.utc(timeMs))),
            Der.seq(Der.oid(MESSAGE_DIGEST), Der.set(Der.octets(digest))),
            // which certificate signed, so the signer can't be swapped for another with the same key
            Der.seq(Der.oid(SIGNING_CERT_V2), Der.set(Der.seq(Der.seq(Der.seq(Der.octets(certHash)))))),
        )
        val signedSet = Der.set(*attrs.toTypedArray())
        val ec = key is ECKey || key.algorithm.equals("EC", true)
        val sig = Signature.getInstance(if (ec) "SHA256withECDSA" else "SHA256withRSA").run {
            initSign(key); update(signedSet); sign()
        }
        val sha256 = Der.seq(Der.oid(SHA256), Der.nul())
        val sigAlg = if (ec) Der.seq(Der.oid("1.2.840.10045.4.3.2")) else Der.seq(Der.oid(RSA), Der.nul())
        val signerInfo = Der.seq(
            Der.int(1),
            Der.seq(cert.issuerX500Principal.encoded, Der.int(cert.serialNumber)),
            sha256,
            byteArrayOf(0xA0.toByte()) + signedSet.copyOfRange(1, signedSet.size), // [0] IMPLICIT SET
            sigAlg,
            Der.octets(sig),
        )
        val signedData = Der.seq(
            Der.int(1),
            Der.set(sha256),
            Der.seq(Der.oid(DATA)),
            Der.ctx(0, *chain.map { it.encoded }.toTypedArray()),
            Der.set(signerInfo),
        )
        return Der.seq(Der.oid(SIGNED_DATA), Der.ctx(0, signedData))
    }

    /** What checking a signature found. */
    data class Checked(
        /** The signed bytes are as they were signed. */
        val intact: Boolean,
        val signer: X509Certificate?,
        /** Every certificate the signature carries, the signer's first. */
        val certs: List<X509Certificate>,
        /** When the signature says it was made, if it says. */
        val timeMs: Long?,
        /** Why it couldn't be checked, if it couldn't. */
        val problem: String? = null,
    )

    fun verify(content: ByteArray, cms: ByteArray): Checked = verify(cms) { sink -> sink(content, 0, content.size) }

    /** Checks [cms] against signed bytes that [feed] passes, a piece at a time, to the sink it is given. */
    fun verify(cms: ByteArray, feed: ((ByteArray, Int, Int) -> Unit) -> Unit): Checked {
        val root = try { Der.read(cms) } catch (e: Der.Bad) { return Checked(false, null, emptyList(), null, "the signature data can't be read") }
        try {
            if (root[0].oid != SIGNED_DATA) return Checked(false, null, emptyList(), null, "this kind of signature isn't supported")
            val sd = root.ctx(0)!![0]
            val cf = CertificateFactory.getInstance("X.509")
            val certs = sd.ctx(0)?.kids.orEmpty().filter { it.tag == 0x30 }.mapNotNull {
                runCatching { cf.generateCertificate(ByteArrayInputStream(it.raw)) as X509Certificate }.getOrNull()
            }
            val infos = sd.kids.last { it.tag == 0x31 }
            val si = infos.kids.firstOrNull() ?: return Checked(false, null, certs, null, "the signature has no signer")
            var k = 1
            val sid = si[k++]
            val signer = certs.firstOrNull { c ->
                if (sid.tag == 0x30) c.issuerX500Principal.encoded.contentEquals(sid[0].raw) && c.serialNumber == sid[1].int
                else keyId(c)?.contentEquals(sid.octets) == true
            }
            val ordered = listOfNotNull(signer) + certs.filter { it !== signer }
            val digestName = DIGESTS[si[k++][0].oid] ?: return Checked(false, signer, ordered, null, "it uses a digest MockOpen doesn't know")
            val attrs = si.kids.getOrNull(k)?.takeIf { it.tag == 0xA0 }
            if (attrs != null) k++
            val sigAlgOid = si[k++][0].oid
            val sigBytes = si[k].octets
            if (signer == null) return Checked(false, null, ordered, null, "the signer's certificate isn't in the file")

            val digest = MessageDigest.getInstance(digestName).run { feed { b, o, n -> update(b, o, n) }; digest() }
            var time: Long? = null
            val signedBytes = if (attrs != null) {
                val md = attrs.kids.firstOrNull { it[0].oid == MESSAGE_DIGEST }?.get(1)?.get(0)?.octets
                    ?: return Checked(false, signer, ordered, null, "the signature has no digest of the file")
                attrs.kids.firstOrNull { it[0].oid == SIGNING_TIME }?.get(1)?.get(0)?.let { time = timeOf(it) }
                if (!md.contentEquals(digest)) return Checked(false, signer, ordered, time)
                // The signed attributes are signed as a SET, not under their [0] tag.
                byteArrayOf(0x31) + attrs.raw.copyOfRange(1, attrs.raw.size)
            } else null
            val alg = SIG_ALGS[sigAlgOid] ?: run {
                val d = digestName.replace("-", "")
                when {
                    sigAlgOid == RSA -> "${d}withRSA"
                    sigAlgOid == EC_KEY -> "${d}withECDSA"
                    else -> return Checked(false, signer, ordered, time, "it uses a kind of signature MockOpen doesn't know")
                }
            }
            val ok = Signature.getInstance(alg).run {
                initVerify(signer.publicKey)
                if (signedBytes != null) update(signedBytes) else feed { b, o, n -> update(b, o, n) }
                verify(sigBytes)
            }
            return Checked(ok, signer, ordered, time)
        } catch (e: Exception) {
            if (e is IndexOutOfBoundsException || e is NullPointerException || e is Der.Bad || e is ClassCastException)
                return Checked(false, null, emptyList(), null, "the signature data can't be read")
            throw e
        }
    }

    private fun keyId(c: X509Certificate): ByteArray? =
        c.getExtensionValue("2.5.29.14")?.let { runCatching { Der.read(Der.read(it).octets).octets }.getOrNull() }

    private fun timeOf(n: Der.Node): Long? = runCatching {
        val s = String(n.body, Charsets.US_ASCII)
        val f = if (n.tag == 0x17) "yyMMddHHmmss'Z'" else "yyyyMMddHHmmss'Z'"
        java.text.SimpleDateFormat(f, java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(s)!!.time
    }.getOrNull()

    /** The common name in [c]'s subject, or the whole subject if it has none. */
    fun nameOf(c: X509Certificate, issuer: Boolean = false): String {
        val dn = (if (issuer) c.issuerX500Principal else c.subjectX500Principal).getName(javax.security.auth.x500.X500Principal.RFC2253)
        return Regex("(?:^|,)CN=((?:\\\\.|[^,])*)").find(dn)?.groupValues?.get(1)?.replace("\\", "") ?: dn
    }

}
