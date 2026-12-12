package com.kaan.xrc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.Socket;
import java.security.KeyPair;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509KeyManager;
import javax.net.ssl.X509TrustManager;

final class LocalAdbTls {
    static SSLSocket wrap(Socket socket, KeyPair keys) throws Exception {
        X509Certificate certificate = certificate(keys);
        String alias = "adb";
        X509KeyManager identity = new X509KeyManager() {
            @Override public String[] getClientAliases(String type, Principal[] issuers) {
                return new String[] { alias };
            }
            @Override public String chooseClientAlias(String[] types, Principal[] issuers, Socket s) {
                return alias;
            }
            @Override public String[] getServerAliases(String type, Principal[] issuers) { return null; }
            @Override public String chooseServerAlias(String type, Principal[] issuers, Socket s) { return null; }
            @Override public X509Certificate[] getCertificateChain(String name) {
                return alias.equals(name) ? new X509Certificate[] { certificate } : null;
            }
            @Override public PrivateKey getPrivateKey(String name) {
                return alias.equals(name) ? keys.getPrivate() : null;
            }
        };

        // adbd uses a self-signed server certificate. The caller restricts the socket to loopback.
        X509TrustManager localDaemon = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String method) {}
            @Override public void checkServerTrusted(X509Certificate[] chain, String method) {}
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(new KeyManager[] { identity }, new TrustManager[] { localDaemon }, null);
        SSLSocket tls = (SSLSocket) context.getSocketFactory()
                .createSocket(socket, "127.0.0.1", socket.getPort(), true);
        tls.setEnabledProtocols(new String[] { "TLSv1.3" });
        return tls;
    }

    static X509Certificate certificate(KeyPair keys) throws Exception {
        byte[] sha256Rsa = der(0x30,
                der(6, new byte[] {42, (byte) 134, 72, (byte) 134, (byte) 247, 13, 1, 1, 11}),
                der(5));
        byte[] name = der(0x30, der(0x31, der(0x30, der(6, new byte[] {85, 4, 3}),
                der(12, ascii("Xiaomi RC Bridge")))));
        byte[] validity = der(0x30, der(24, ascii("20200101000000Z")),
                der(24, ascii("20991231235959Z")));
        byte[] body = der(0x30, der(2, new byte[] {1}), sha256Rsa, name, validity, name,
                keys.getPublic().getEncoded());
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(keys.getPrivate());
        signer.update(body);
        byte[] certificate = der(0x30, body, sha256Rsa, der(3, new byte[] {0}, signer.sign()));
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(certificate));
    }

    private static byte[] ascii(String value) {
        return value.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static byte[] der(int tag, byte[]... values) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int length = 0;
        for (byte[] value : values) length += value.length;
        output.write(tag);
        if (length < 128) {
            output.write(length);
        } else if (length <= 255) {
            output.write(0x81);
            output.write(length);
        } else {
            output.write(0x82);
            output.write(length >> 8);
            output.write(length & 255);
        }
        for (byte[] value : values) output.write(value, 0, value.length);
        return output.toByteArray();
    }
}
