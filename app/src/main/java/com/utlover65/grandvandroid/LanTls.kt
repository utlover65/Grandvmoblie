package com.utlover65.grandvandroid

import android.content.Context
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import java.io.File
import java.io.FileReader
import java.io.StringWriter
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.TimeUnit

/** Generates a private LAN root CA and a host certificate for the current local IPv4 interfaces. */
object LanTls {
    private const val ALIAS = "grandv-lan"
    private const val PASSWORD = "grandv-android-keystore"
    private val bc by lazy { BouncyCastleProvider() }

    data class Material(
        val keyStore: KeyStore,
        val rootCertificate: ByteArray,
        val fingerprint: String,
        val certFile: File
    )

    @Synchronized fun generate(context: Context): Material {
        val dir = File(context.filesDir, "lan-tls").apply { mkdirs() }
        val rootCertFile = File(dir, "lan-root-ca.pem")
        val rootKeyFile = File(dir, "lan-root-ca-key.pem")
        val serverCertFile = File(dir, "lan-server.pem")
        val serverKeyFile = File(dir, "lan-server-key.pem")

        if (!rootCertFile.isFile || !rootKeyFile.isFile) {
            val rootPair = rsaPair()
            val rootCert = createRootCertificate(rootPair)
            writePem(rootCertFile, rootCert)
            writePem(rootKeyFile, rootPair.private)
            serverCertFile.delete()
            serverKeyFile.delete()
        }

        val root = readCertificate(rootCertFile)
        val rootKey = readPrivateKey(rootKeyFile)
        root.checkValidity()
        root.verify(root.publicKey)

        val currentIps = LanDiscovery.localIpv4()
        val priorServer = serverCertFile.takeIf { it.isFile }?.let { runCatching { readCertificate(it) }.getOrNull() }
        val leafNeedsRenewal = priorServer == null || runCatching {
            priorServer.checkValidity()
            priorServer.verify(root.publicKey)
            val sans = priorServer.subjectAlternativeNames.orEmpty().mapNotNull { row ->
                if (row.size < 2) null else when (val value = row[1]) {
                    is String -> value
                    is ByteArray -> runCatching { java.net.InetAddress.getByAddress(value).hostAddress }.getOrNull()
                    else -> value?.toString()
                }
            }.toSet()
            currentIps.any { it !in sans } || "localhost" !in sans || "127.0.0.1" !in sans
        }.getOrDefault(true)

        if (leafNeedsRenewal || !serverKeyFile.isFile) {
            val serverPair = rsaPair()
            val serverCert = createServerCertificate(root, rootKey, serverPair, currentIps)
            writePem(serverCertFile, serverCert)
            writePem(serverKeyFile, serverPair.private)
        }

        val server = readCertificate(serverCertFile)
        val serverKey = readPrivateKey(serverKeyFile)
        server.checkValidity()
        server.verify(root.publicKey)
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, PASSWORD.toCharArray())
            setKeyEntry(ALIAS, serverKey, PASSWORD.toCharArray(), arrayOf(server, root))
        }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(root.encoded)
            .joinToString(":") { "%02X".format(it) }
        GrandVDiagnostics.record("TLS", "LAN certificate ready; root SHA-256 $fingerprint")
        return Material(keyStore, root.encoded, fingerprint, rootCertFile)
    }

    fun certificateFile(context: Context): File? =
        File(context.filesDir, "lan-tls/lan-root-ca.pem").takeIf { it.isFile }

    fun rootDer(context: Context): ByteArray? = certificateFile(context)?.let { readCertificate(it).encoded }

    private fun createRootCertificate(pair: KeyPair): X509Certificate {
        val now = System.currentTimeMillis()
        val name = X500Name("CN=GrandV Android LAN Root CA")
        val builder = JcaX509v3CertificateBuilder(
            name, serial(), Date(now - TimeUnit.MINUTES.toMillis(5)),
            Date(now + TimeUnit.DAYS.toMillis(3650)), name, pair.public
        )
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(1))
        builder.addExtension(Extension.keyUsage, true,
            KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign or KeyUsage.digitalSignature))
        builder.addExtension(Extension.subjectKeyIdentifier, false,
            JcaX509ExtensionUtils().createSubjectKeyIdentifier(pair.public))
        return JcaX509CertificateConverter().setProvider(bc).getCertificate(
            builder.build(JcaContentSignerBuilder("SHA256withRSA").setProvider(bc).build(pair.private))
        ).also { it.checkValidity(Date(now)); it.verify(pair.public) }
    }

    private fun createServerCertificate(
        root: X509Certificate,
        rootKey: PrivateKey,
        serverPair: KeyPair,
        ips: List<String>
    ): X509Certificate {
        val now = System.currentTimeMillis()
        val issuer = X500Name.getInstance(root.subjectX500Principal.encoded)
        val subject = X500Name("CN=GrandV Android LAN Server")
        val builder = JcaX509v3CertificateBuilder(
            issuer, serial(), Date(now - TimeUnit.MINUTES.toMillis(5)),
            Date(now + TimeUnit.DAYS.toMillis(825)), subject, serverPair.public
        )
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(Extension.keyUsage, true,
            KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment))
        builder.addExtension(Extension.extendedKeyUsage, false,
            ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
        val san = mutableListOf(
            GeneralName(GeneralName.dNSName, "localhost"),
            GeneralName(GeneralName.iPAddress, "127.0.0.1")
        )
        ips.forEach { ip -> runCatching { san.add(GeneralName(GeneralName.iPAddress, ip)) } }
        builder.addExtension(Extension.subjectAlternativeName, false, GeneralNames(san.toTypedArray()))
        builder.addExtension(Extension.authorityKeyIdentifier, false,
            JcaX509ExtensionUtils().createAuthorityKeyIdentifier(root))
        builder.addExtension(Extension.subjectKeyIdentifier, false,
            JcaX509ExtensionUtils().createSubjectKeyIdentifier(serverPair.public))
        return JcaX509CertificateConverter().setProvider(bc).getCertificate(
            builder.build(JcaContentSignerBuilder("SHA256withRSA").setProvider(bc).build(rootKey))
        ).also { it.checkValidity(Date(now)); it.verify(root.publicKey) }
    }

    private fun rsaPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun serial(): BigInteger = BigInteger(159, SecureRandom()).abs().let {
        if (it == BigInteger.ZERO) BigInteger.ONE else it
    }

    private fun writePem(file: File, value: Any) {
        val temp = File(file.parentFile, file.name + ".new")
        StringWriter().also { out -> JcaPEMWriter(out).use { it.writeObject(value) } }
            .toString().also { temp.writeText(it, Charsets.UTF_8) }
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
    }

    private fun readCertificate(file: File): X509Certificate = file.inputStream().use {
        java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
    }

    private fun readPrivateKey(file: File): PrivateKey = FileReader(file).use { reader ->
        PEMParser(reader).use { parser ->
            val obj = parser.readObject()
            val converter = JcaPEMKeyConverter().setProvider(bc)
            when (obj) {
                is org.bouncycastle.asn1.pkcs.PrivateKeyInfo -> converter.getPrivateKey(obj)
                is org.bouncycastle.openssl.PEMKeyPair -> converter.getKeyPair(obj).private
                else -> error("Unsupported private key PEM format")
            }
        }
    }
}
