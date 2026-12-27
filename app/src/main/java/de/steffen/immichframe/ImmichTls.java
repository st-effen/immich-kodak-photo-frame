package de.steffen.immichframe;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

final class ImmichTls {
    private static volatile SSLSocketFactory socketFactory;

    private ImmichTls() {
    }

    static SSLSocketFactory socketFactory(Context context)
            throws GeneralSecurityException, IOException {
        SSLSocketFactory cached = socketFactory;
        if (cached != null) {
            return cached;
        }

        synchronized (ImmichTls.class) {
            if (socketFactory == null) {
                socketFactory = createSocketFactory(context.getApplicationContext());
            }
            return socketFactory;
        }
    }

    private static SSLSocketFactory createSocketFactory(Context context)
            throws GeneralSecurityException, IOException {
        TrustManagerFactory systemFactory =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        systemFactory.init((KeyStore) null);
        X509TrustManager systemTrust = findTrustManager(systemFactory.getTrustManagers());

        CertificateFactory certificates = CertificateFactory.getInstance("X.509");
        Certificate root;
        try (InputStream input = context.getResources().openRawResource(R.raw.isrg_root_x1)) {
            root = certificates.generateCertificate(input);
        }

        KeyStore extraRoots = KeyStore.getInstance(KeyStore.getDefaultType());
        extraRoots.load(null, null);
        extraRoots.setCertificateEntry("isrg-root-x1", root);

        TrustManagerFactory extraFactory =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        extraFactory.init(extraRoots);
        X509TrustManager letsEncryptTrust = findTrustManager(extraFactory.getTrustManagers());

        X509TrustManager combinedTrust = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                systemTrust.checkClientTrusted(chain, authType);
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                try {
                    systemTrust.checkServerTrusted(chain, authType);
                } catch (CertificateException systemFailure) {
                    try {
                        letsEncryptTrust.checkServerTrusted(chain, authType);
                    } catch (CertificateException letsEncryptFailure) {
                        letsEncryptFailure.addSuppressed(systemFailure);
                        throw letsEncryptFailure;
                    }
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                X509Certificate[] systemIssuers = systemTrust.getAcceptedIssuers();
                X509Certificate[] extraIssuers = letsEncryptTrust.getAcceptedIssuers();
                X509Certificate[] issuers =
                        Arrays.copyOf(systemIssuers, systemIssuers.length + extraIssuers.length);
                System.arraycopy(extraIssuers, 0, issuers, systemIssuers.length, extraIssuers.length);
                return issuers;
            }
        };

        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(null, new TrustManager[]{combinedTrust}, null);
        return sslContext.getSocketFactory();
    }

    private static X509TrustManager findTrustManager(TrustManager[] trustManagers)
            throws GeneralSecurityException {
        for (TrustManager trustManager : trustManagers) {
            if (trustManager instanceof X509TrustManager) {
                return (X509TrustManager) trustManager;
            }
        }
        throw new GeneralSecurityException("No X.509 trust manager is available.");
    }
}
