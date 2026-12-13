package app.folio

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import javax.security.auth.x500.X500Principal

/**
 * The user's digital IDs, kept in Android's key store: the private key can sign but can never be read back
 * out, not even by MockOpen. An ID is made on the phone (a self-made certificate) or imported from a
 * .p12 / .pfx file, which is then not needed any more.
 */
object DigitalIds {
    private const val PREFIX = "mockopen-id-"

    class Id(val alias: String, val chain: List<X509Certificate>) {
        val cert get() = chain.first()
        val name get() = Cms.nameOf(cert)
        /** Made on this phone, so no one vouches for who it says it is. */
        val selfMade get() = cert.subjectX500Principal == cert.issuerX500Principal
        val issuer get() = Cms.nameOf(cert, issuer = true)
        val expires: Date get() = cert.notAfter
        val key: PrivateKey get() = store().getKey(alias, null) as PrivateKey
    }

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun list(): List<Id> {
        val ks = store()
        return ks.aliases().toList().filter { it.startsWith(PREFIX) }.mapNotNull { a ->
            ks.getCertificateChain(a)?.map { it as X509Certificate }?.takeIf { it.isNotEmpty() }?.let { Id(a, it) }
        }.sortedBy { it.name.lowercase() }
    }

    /** Makes a new ID for [name] (and [email], if given), valid for ten years. */
    fun create(name: String, email: String?): Id {
        val alias = PREFIX + System.currentTimeMillis()
        val dn = buildString {
            append("CN=").append(escape(name.trim()))
            if (!email.isNullOrBlank()) append(", EMAILADDRESS=").append(escape(email.trim()))
        }
        val now = System.currentTimeMillis()
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .setCertificateSubject(X500Principal(dn))
            .setCertificateSerialNumber(BigInteger(63, SecureRandom()))
            .setCertificateNotBefore(Date(now - 60_000))
            .setCertificateNotAfter(Date(now + 3_650L * 86_400_000))
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
        return list().first { it.alias == alias }
    }

    class WrongPassword : Exception()
    class NoKey : Exception()

    /** Imports the first key in a .p12 / .pfx file. Throws [WrongPassword] or [NoKey]. */
    fun import(bytes: ByteArray, password: CharArray): Id {
        val p12 = KeyStore.getInstance("PKCS12")
        try { p12.load(bytes.inputStream(), password) } catch (e: java.io.IOException) {
            if (e.cause is java.security.UnrecoverableKeyException || e.message?.contains("password", true) == true || e.message?.contains("mac", true) == true) throw WrongPassword()
            throw e
        }
        val a = p12.aliases().toList().firstOrNull { p12.isKeyEntry(it) } ?: throw NoKey()
        val key = try { p12.getKey(a, password) as? PrivateKey } catch (e: java.security.UnrecoverableKeyException) { throw WrongPassword() } ?: throw NoKey()
        val chain = p12.getCertificateChain(a)?.map { it as X509Certificate }?.takeIf { it.isNotEmpty() } ?: throw NoKey()
        val alias = PREFIX + System.currentTimeMillis()
        val protection = KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .build()
        store().setEntry(alias, KeyStore.PrivateKeyEntry(key, chain.toTypedArray()), protection)
        return list().first { it.alias == alias }
    }

    fun delete(id: Id) = store().deleteEntry(id.alias)

    /**
     * Who vouches for the signer of a signature carrying [certs] (the signer's first): the user's own ID; an
     * authority Android trusts (the same list it uses for secure websites, which holds few document-signing
     * authorities); the signer alone (a self-made ID); or someone MockOpen can't check.
     */
    fun identity(certs: List<X509Certificate>): PdfSign.Identity {
        val signer = certs.first()
        if (list().any { it.cert == signer }) return PdfSign.Identity.Own
        val roots = systemRoots
        var cur = signer
        repeat(10) {
            if (roots.any { it.subjectX500Principal == cur.issuerX500Principal && issued(it, cur) }) return PdfSign.Identity.Trusted
            if (cur.issuerX500Principal == cur.subjectX500Principal)
                return if (cur === signer && issued(cur, cur)) PdfSign.Identity.SelfMade else PdfSign.Identity.Unknown
            cur = certs.firstOrNull { it !== cur && it.subjectX500Principal == cur.issuerX500Principal && issued(it, cur) }
                ?: return PdfSign.Identity.Unknown
        }
        return PdfSign.Identity.Unknown
    }

    private fun issued(by: X509Certificate, c: X509Certificate) = runCatching { c.verify(by.publicKey) }.isSuccess

    private val systemRoots: List<X509Certificate> by lazy {
        runCatching {
            val ks = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            ks.aliases().toList().mapNotNull { ks.getCertificate(it) as? X509Certificate }
        }.getOrDefault(emptyList())
    }

    /** [s] as one value of a distinguished name: the characters that mean something there get a backslash. */
    private fun escape(s: String) = buildString { for (c in s) { if (c in SPECIAL) append(BACKSLASH); append(c) } }
    private const val BACKSLASH = '\\'
    private const val SPECIAL = ",+\"<>;=\\"
}
