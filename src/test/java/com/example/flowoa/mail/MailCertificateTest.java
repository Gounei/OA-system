package com.example.flowoa.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MailCertificateTest {
    @Test
    void producesMatchingPemPairAndRemovesTemporaryKeys(@TempDir Path directory) throws Exception {
        var pair = MailCertificate.generate(directory);
        assertThat(directory).isEmptyDirectory();
        assertThat(pair.toString()).doesNotContain(pair.privateKeyPem());
        var publicFile = Files.writeString(directory.resolve("mail.pem"), pair.certificatePem());
        X509Certificate certificate;
        try (var input = Files.newInputStream(publicFile)) {
            certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(input);
        }
        certificate.checkValidity();
        certificate.verify(certificate.getPublicKey());
        assertThat(certificate.getSubjectX500Principal().getName()).isEqualTo("CN=mail.flowoa.test");
        assertThat(certificate.getSubjectAlternativeNames())
                .containsExactlyInAnyOrder(List.of(2, "localhost"), List.of(2, "mail.flowoa.test"), List.of(7, "127.0.0.1"));
        assertThat(Duration.between(certificate.getNotBefore().toInstant(), certificate.getNotAfter().toInstant()))
                .isEqualTo(Duration.ofDays(825));

        var encoded = pair.privateKeyPem().replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "");
        var key = KeyFactory.getInstance("EC")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(encoded)));
        var signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(key);
        signature.update(certificate.getEncoded());
        var signed = signature.sign();
        signature.initVerify(certificate);
        signature.update(certificate.getEncoded());
        assertThat(signature.verify(signed)).isTrue();
        assertThat(MailCertificate.trust(publicFile).getProtocol()).isEqualTo("TLS");
    }

    @Test
    void rejectsMissingOrInvalidTrustAnchor(@TempDir Path directory) throws IOException {
        var path = directory.resolve("mail.pem");
        assertThatIOException().isThrownBy(() -> MailCertificate.trust(path));
        Files.writeString(path, "invalid");
        assertThatIOException().isThrownBy(() -> MailCertificate.trust(path));
    }
}
