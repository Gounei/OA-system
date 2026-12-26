package com.example.flowoa.mail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** 本机演示使用独立证书，不修改 JVM 或操作系统的信任库。 */
record MailCertificate(String certificatePem, String privateKeyPem) {
    static MailCertificate generate(Path directory) throws IOException, InterruptedException {
        var temp = Files.createTempDirectory(directory, ".keytool-");
        var store = temp.resolve("mail.p12");
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        char[] password = HexFormat.of().formatHex(random).toCharArray();
        try {
            var keytool = Path.of(System.getProperty("java.home"), "bin",
                    System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool");
            var builder = new ProcessBuilder(keytool.toString(), "-genkeypair", "-noprompt",
                    "-alias", "mail", "-keyalg", "EC", "-groupname", "secp256r1",
                    "-dname", "CN=mail.flowoa.test", "-ext", "SAN=DNS:localhost,DNS:mail.flowoa.test,IP:127.0.0.1",
                    "-validity", "825", "-storetype", "PKCS12", "-keystore", store.toString(),
                    "-storepass:env", "FLOWOA_KEYSTORE_PASSWORD");
            builder.environment().put("FLOWOA_KEYSTORE_PASSWORD", new String(password));
            var process = builder.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    throw new IOException("无法使用 JDK keytool 生成本机邮件证书");
                }
            } finally {
                if (process.isAlive()) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            }
            var keys = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(store)) {
                keys.load(input, password);
            }
            return new MailCertificate(pem("CERTIFICATE", keys.getCertificate("mail").getEncoded()),
                    pem("PRIVATE KEY", keys.getKey("mail", password).getEncoded()));
        } catch (GeneralSecurityException error) {
            throw new IOException("读取本机邮件证书失败", error);
        } finally {
            Arrays.fill(password, '\0');
            Files.deleteIfExists(store);
            Files.deleteIfExists(temp);
        }
    }

    private static String pem(String type, byte[] bytes) {
        String text = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(bytes);
        return "-----BEGIN " + type + "-----\n" + text + "\n-----END " + type + "-----\n";
    }

    static SSLContext trust(Path certificate) throws IOException {
        try (var input = Files.newInputStream(certificate)) {
            var cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(input);
            cert.checkValidity();
            var anchors = KeyStore.getInstance("PKCS12");
            anchors.load(null, null);
            anchors.setCertificateEntry("mail", cert);
            var managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            managers.init(anchors);
            var context = SSLContext.getInstance("TLS");
            context.init(null, managers.getTrustManagers(), null);
            return context;
        } catch (GeneralSecurityException error) {
            throw new IOException("本机邮件证书无效或已过期", error);
        }
    }

    @Override
    public String toString() {
        return "MailCertificate[redacted]";
    }
}
