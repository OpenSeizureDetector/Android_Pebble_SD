package uk.org.openseizuredetector.pairing;

import java.security.GeneralSecurityException;

/** Encrypts the pairing secrets before they are written to SharedPreferences. */
public interface SecretCipher {
    byte[] encrypt(byte[] plain) throws GeneralSecurityException;

    byte[] decrypt(byte[] encrypted) throws GeneralSecurityException;
}
