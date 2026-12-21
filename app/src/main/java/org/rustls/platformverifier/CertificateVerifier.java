package org.rustls.platformverifier;

import android.content.Context;
import android.net.http.X509TrustManagerExtensions;
import android.util.Log;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.cert.CertPathValidator;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateFactory;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.CertificateParsingException;
import java.security.cert.PKIXBuilderParameters;
import java.security.cert.PKIXRevocationChecker;
import java.security.cert.X509Certificate;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import javax.security.auth.x500.X500Principal;

/**
 * Android half of rustls-platform-verifier, which the Nym core calls over JNI to check TLS
 * certificates against the phone's trust store.
 *
 * <p>This follows the upstream component (org.rustls:rustls-platform-verifier 0.2.0) step for
 * step, with one change in the revocation check. Upstream reports any failure of that check
 * as "revoked". Android fails it with "Certificate does not specify OCSP responder" for
 * certificates that carry no OCSP address, which is most Let's Encrypt certificates since
 * 2025, so working servers were refused at random. Here only a certificate the check finds
 * revoked is refused; "couldn't tell" passes, the same soft-fail browsers use.
 */
public final class CertificateVerifier {
    private static final String TAG = "rustls-platform-verifier-android";

    private static final CertificateFactory certFactory;
    private static final HashSet<Map.Entry<X500Principal, PublicKey>> systemTrustAnchorCache = new HashSet<>();
    private static final File systemCertificateDirectory;
    private static final KeyStore systemKeystore;
    private static volatile X509TrustManagerExtensions systemTrustManager;
    private static volatile boolean trustManagerLoaded;

    static {
        try {
            certFactory = CertificateFactory.getInstance("X.509");
        } catch (CertificateException e) {
            throw new IllegalStateException(e);
        }
        String root = System.getenv("ANDROID_ROOT");
        systemCertificateDirectory = root != null ? new File(root.concat("/etc/security/cacerts")) : null;
        KeyStore store;
        try {
            store = KeyStore.getInstance("AndroidCAStore");
        } catch (KeyStoreException e) {
            store = null;
        }
        systemKeystore = store;
    }

    private CertificateVerifier() {}

    private static X509TrustManagerExtensions trustManager() {
        if (trustManagerLoaded) return systemTrustManager;
        synchronized (CertificateVerifier.class) {
            if (!trustManagerLoaded) {
                systemTrustManager = makeTrustManager(systemKeystore);
                trustManagerLoaded = true;
            }
            return systemTrustManager;
        }
    }

    private static X509TrustManagerExtensions makeTrustManager(KeyStore keystore) {
        try {
            if (keystore != null) keystore.load(null);
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(keystore);
            for (TrustManager manager : factory.getTrustManagers()) {
                if (manager instanceof X509TrustManager) {
                    return new X509TrustManagerExtensions((X509TrustManager) manager);
                }
            }
            Log.e(TAG, "failed to find a usable trust manager");
            return null;
        } catch (Exception e) {
            Log.w(TAG, "exception thrown creating a TrustManager: " + e);
            return null;
        }
    }

    @SuppressWarnings("unused") // Called from Rust.
    private static VerificationResult verifyCertificateChain(
            Context context,
            String serverName,
            String authMethod,
            String[] allowedEkus,
            byte[] ocspResponse,
            long time,
            byte[][] certChain) {
        List<X509Certificate> certificateChain = new ArrayList<>();
        try {
            for (byte[] der : certChain) {
                certificateChain.add((X509Certificate) certFactory.generateCertificate(new ByteArrayInputStream(der)));
            }
        } catch (CertificateException e) {
            return new VerificationResult(VerificationResult.INVALID_ENCODING);
        }

        X509Certificate leaf = certificateChain.get(0);
        try {
            leaf.checkValidity(new Date(time));
        } catch (CertificateExpiredException | CertificateNotYetValidException e) {
            return new VerificationResult(VerificationResult.EXPIRED);
        }

        try {
            List<String> ekus = leaf.getExtendedKeyUsage();
            if (ekus != null) {
                boolean allowed = false;
                for (String eku : ekus) {
                    for (String ok : allowedEkus) {
                        if (ok.equals(eku)) {
                            allowed = true;
                            break;
                        }
                    }
                    if (allowed) break;
                }
                if (!allowed) return new VerificationResult(VerificationResult.INVALID_EXTENSION);
            }
        } catch (CertificateParsingException e) {
            return new VerificationResult(VerificationResult.INVALID_EXTENSION);
        } catch (NullPointerException e) {
            Log.w(TAG, "exception handling certificate EKU");
            return new VerificationResult(VerificationResult.INVALID_EXTENSION);
        }

        X509TrustManagerExtensions trustManager = trustManager();
        if (trustManager == null) return new VerificationResult(VerificationResult.UNAVAILABLE);
        KeyStore keystore = systemKeystore;

        List<X509Certificate> validChain;
        try {
            validChain = trustManager.checkServerTrusted(
                    certificateChain.toArray(new X509Certificate[0]), authMethod, serverName);
        } catch (CertificateException e) {
            return new VerificationResult(VerificationResult.UNKNOWN_CERT, e.toString());
        }

        // Without a stapled response, revocation is only checked for chains that end in a
        // root shipped with the system; user-added roots (corporate proxies) are left alone.
        if (ocspResponse == null && !isKnownRoot(validChain.get(validChain.size() - 1), keystore)) {
            return new VerificationResult(VerificationResult.OK);
        }

        try {
            PKIXBuilderParameters parameters = new PKIXBuilderParameters(keystore, null);
            CertPathValidator validator = CertPathValidator.getInstance("PKIX");
            PKIXRevocationChecker revocationChecker = (PKIXRevocationChecker) validator.getRevocationChecker();
            revocationChecker.setOptions(EnumSet.of(
                    PKIXRevocationChecker.Option.SOFT_FAIL,
                    PKIXRevocationChecker.Option.ONLY_END_ENTITY));
            if (ocspResponse != null) {
                revocationChecker.setOcspResponses(Collections.singletonMap(leaf, ocspResponse));
            }
            parameters.setCertPathCheckers(Collections.singletonList(revocationChecker));
            parameters.setRevocationEnabled(false);
            validator.validate(certFactory.generateCertPath(validChain), parameters);
        } catch (CertPathValidatorException e) {
            if (e.getReason() == CertPathValidatorException.BasicReason.REVOKED) {
                return new VerificationResult(VerificationResult.REVOKED, e.toString());
            }
            // The chain is already trusted; the revocation status just couldn't be determined.
            Log.w(TAG, "revocation status unknown, accepting: " + e.getMessage());
        } catch (Exception e) {
            Log.w(TAG, "revocation check unavailable, accepting: " + e);
        }
        return new VerificationResult(VerificationResult.OK);
    }

    /** True when [root] is one of the system's built-in roots rather than a user-added one. */
    private static boolean isKnownRoot(X509Certificate root, KeyStore keystore) {
        if (keystore == null || systemCertificateDirectory == null) return false;
        Map.Entry<X500Principal, PublicKey> key =
                new AbstractMap.SimpleImmutableEntry<>(root.getSubjectX500Principal(), root.getPublicKey());
        synchronized (systemTrustAnchorCache) {
            if (systemTrustAnchorCache.contains(key)) return true;
        }
        String hash;
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(root.getSubjectX500Principal().getEncoded());
            char[] hex = "0123456789abcdef".toCharArray();
            char[] out = new char[8];
            for (int i = 0; i < 4; i++) {
                int b = digest[3 - i];
                out[i * 2] = hex[(b >> 4) & 15];
                out[i * 2 + 1] = hex[b & 15];
            }
            hash = new String(out);
        } catch (Exception e) {
            return false;
        }
        for (int i = 0; ; i++) {
            String alias = hash + "." + i;
            if (!new File(systemCertificateDirectory, alias).exists()) return false;
            java.security.cert.Certificate anchor;
            try {
                anchor = keystore.getCertificate("system:" + alias);
            } catch (KeyStoreException e) {
                return false;
            }
            if (anchor == null) continue;
            if (!(anchor instanceof X509Certificate)) {
                Log.e(TAG, "anchor is not a certificate, alias: " + alias);
                continue;
            }
            X509Certificate candidate = (X509Certificate) anchor;
            if (root.getSubjectX500Principal().equals(candidate.getSubjectX500Principal())
                    && root.getPublicKey().equals(candidate.getPublicKey())) {
                synchronized (systemTrustAnchorCache) {
                    systemTrustAnchorCache.add(key);
                }
                return true;
            }
        }
    }
}
