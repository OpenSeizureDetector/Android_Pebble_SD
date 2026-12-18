package uk.org.openseizuredetector.motd;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Verifies a detached ECDSA (P-256, SHA-256) signature over the exact bytes of a MOTD file.
 *
 * The signature is DER encoded and base64 text, which is what
 * <code>openssl dgst -sha256 -sign key.pem file | base64</code> produces.  The public key is the
 * base64 of the DER SubjectPublicKeyInfo, i.e.
 * <code>openssl ec -in key.pem -pubout -outform DER | base64</code>.
 */
public final class MotdSignature {
    private MotdSignature() {}

    /** @return true only if the signature is valid; false for any problem at all. */
    public static boolean verify(byte[] data, String signatureB64, String publicKeyB64) {
        if (data == null || signatureB64 == null || publicKeyB64 == null || publicKeyB64.isEmpty()) {
            return false;
        }
        try {
            // The MIME decoder tolerates line breaks and trailing newlines in the files.
            byte[] keyBytes = Base64.getMimeDecoder().decode(publicKeyB64.trim());
            byte[] sigBytes = Base64.getMimeDecoder().decode(signatureB64.trim());
            PublicKey key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(keyBytes));
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initVerify(key);
            s.update(data);
            return s.verify(sigBytes);
        } catch (Exception e) {
            return false;
        }
    }
}
