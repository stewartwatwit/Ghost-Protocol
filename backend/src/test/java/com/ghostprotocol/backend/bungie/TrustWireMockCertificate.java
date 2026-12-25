package com.ghostprotocol.backend.bungie;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.security.KeyStore;

/**
 * Makes HttpsURLConnection trust WireMock's built-in self-signed certificate
 * for one test class, so the production HTTPS rule needn't be loosened.
 */
public class TrustWireMockCertificate implements BeforeAllCallback, AfterAllCallback {

    private SSLSocketFactory original;
    private HostnameVerifier originalVerifier;

    @Override
    public void beforeAll(ExtensionContext context) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("JKS");
        try (InputStream in = WireMockServer.class.getResourceAsStream("/keystore")) {
            keyStore.load(in, "password".toCharArray());
        }
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keyStore);
        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(null, trust.getTrustManagers(), null);

        original = HttpsURLConnection.getDefaultSSLSocketFactory();
        HttpsURLConnection.setDefaultSSLSocketFactory(sslContext.getSocketFactory());
        // The certificate isn't issued to "localhost"; only that name is excused.
        originalVerifier = HttpsURLConnection.getDefaultHostnameVerifier();
        HttpsURLConnection.setDefaultHostnameVerifier((host, session) -> "localhost".equals(host));
    }

    @Override
    public void afterAll(ExtensionContext context) {
        HttpsURLConnection.setDefaultSSLSocketFactory(original);
        HttpsURLConnection.setDefaultHostnameVerifier(originalVerifier);
    }
}
