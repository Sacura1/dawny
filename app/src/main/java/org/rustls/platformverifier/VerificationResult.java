package org.rustls.platformverifier;

/**
 * What the Rust side of rustls-platform-verifier reads back over JNI: the {@code code} and
 * {@code message} fields, by name. Codes match its VerifierStatus enum.
 */
final class VerificationResult {
    static final int OK = 0;
    static final int UNAVAILABLE = 1;
    static final int EXPIRED = 2;
    static final int UNKNOWN_CERT = 3;
    static final int REVOKED = 4;
    static final int INVALID_ENCODING = 5;
    static final int INVALID_EXTENSION = 6;

    private final int code;
    private final String message;

    VerificationResult(int code, String message) {
        this.code = code;
        this.message = message;
    }

    VerificationResult(int code) {
        this(code, null);
    }
}
