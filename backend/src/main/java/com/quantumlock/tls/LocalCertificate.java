package com.quantumlock.tls;

import java.io.IOException;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

import org.bouncycastle.asn1.ASN1EncodableVector;
import org.bouncycastle.asn1.ASN1Encoding;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DEROctetString;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.ExtensionsGenerator;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x509.TBSCertificate;
import org.bouncycastle.asn1.x509.Time;
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator;
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers;

/**
 * A TLS certificate for the API on this computer, with its private key (KAN-59). It is self-signed: nobody vouches
 * for it, so a client must be given this very certificate to trust (the SDK's trustedCertificate, the dashboard's
 * QL_API_CA, a browser's certificate store). In return no certificate authority, and nobody who could trick one,
 * can stand in for the API.
 *
 * <ul>
 *   <li>Key: elliptic curve P-256, signed with SHA256withECDSA. It works with TLS 1.3, the only version the API
 *       offers.</li>
 *   <li>Names: localhost, 127.0.0.1 and ::1 only. It proves nothing about any other name.</li>
 *   <li>Not a certificate authority (basic constraints, critical), and for TLS servers only: even if someone adds
 *       it to a certificate store and later steals the key, it cannot be used to sign certificates for other
 *       sites.</li>
 *   <li>Valid for 397 days, the longest that browsers accept everywhere.</li>
 * </ul>
 */
public final class LocalCertificate {

    /** How long a new certificate is valid. */
    public static final Duration VALIDITY = Duration.ofDays(397);

    /** Its start lies a little in the past, so a client whose clock is slightly behind accepts it at once. */
    private static final Duration BACKDATED = Duration.ofMinutes(5);

    private static final X500Name NAME = new X500Name("CN=QuantumLock on this computer");

    private final String privateKeyPem;
    private final String certificatePem;

    private LocalCertificate(String privateKeyPem, String certificatePem) {
        this.privateKeyPem = privateKeyPem;
        this.certificatePem = certificatePem;
    }

    /** The private key (PKCS#8) as PEM text. Secret: whoever has it can stand in for the API. */
    public String privateKeyPem() {
        return privateKeyPem;
    }

    /** The certificate as PEM text. Not secret: it is what clients are given to trust. */
    public String certificatePem() {
        return certificatePem;
    }

    /** Never prints the private key. */
    @Override
    public String toString() {
        return "LocalCertificate[private key not shown]";
    }

    /** A new key pair and its certificate, valid from five minutes before {@code now}. */
    public static LocalCertificate create(Instant now) throws GeneralSecurityException, IOException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
        KeyPair keyPair = generator.generateKeyPair();

        AlgorithmIdentifier sha256WithEcdsa = new AlgorithmIdentifier(X9ObjectIdentifiers.ecdsa_with_SHA256);
        V3TBSCertificateGenerator certificate = new V3TBSCertificateGenerator();
        // 127 random bits: positive, and unique for all practical purposes.
        certificate.setSerialNumber(new ASN1Integer(new BigInteger(127, new SecureRandom()).add(BigInteger.ONE)));
        certificate.setIssuer(NAME);
        certificate.setSubject(NAME);
        certificate.setStartDate(new Time(Date.from(now.minus(BACKDATED))));
        certificate.setEndDate(new Time(Date.from(now.plus(VALIDITY))));
        certificate.setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(keyPair.getPublic().getEncoded()));
        certificate.setSignature(sha256WithEcdsa);

        ExtensionsGenerator extensions = new ExtensionsGenerator();
        extensions.addExtension(Extension.basicConstraints, true, new BasicConstraints(false));
        extensions.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.digitalSignature));
        extensions.addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth));
        extensions.addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName[] {
            new GeneralName(GeneralName.dNSName, "localhost"),
            new GeneralName(GeneralName.iPAddress, new DEROctetString(new byte[] {127, 0, 0, 1})),
            new GeneralName(GeneralName.iPAddress, new DEROctetString(ipv6Loopback())),
        }));
        certificate.setExtensions(extensions.generate());
        TBSCertificate toBeSigned = certificate.generateTBSCertificate();

        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(keyPair.getPrivate());
        signer.update(toBeSigned.getEncoded(ASN1Encoding.DER));
        ASN1EncodableVector signed = new ASN1EncodableVector();
        signed.add(toBeSigned);
        signed.add(sha256WithEcdsa);
        signed.add(new DERBitString(signer.sign()));
        byte[] der = new DERSequence(signed).getEncoded(ASN1Encoding.DER);

        return new LocalCertificate(pem("PRIVATE KEY", keyPair.getPrivate().getEncoded()), pem("CERTIFICATE", der));
    }

    private static byte[] ipv6Loopback() {
        byte[] address = new byte[16];
        address[15] = 1;
        return address;
    }

    private static String pem(String label, byte[] der) {
        String body = Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(der);
        return "-----BEGIN " + label + "-----\n" + body + "\n-----END " + label + "-----\n";
    }
}
