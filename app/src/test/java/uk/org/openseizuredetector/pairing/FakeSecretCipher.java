package uk.org.openseizuredetector.pairing;

import java.security.GeneralSecurityException;

/** Stands in for the Keystore cipher, which Robolectric does not provide. */
public final class FakeSecretCipher implements SecretCipher {
    @Override
    public byte[] encrypt(byte[] plain) throws GeneralSecurityException {
        byte[] out = new byte[plain.length + 1];
        out[0] = 0x5a;
        System.arraycopy(plain, 0, out, 1, plain.length);
        return out;
    }

    @Override
    public byte[] decrypt(byte[] encrypted) throws GeneralSecurityException {
        if (encrypted.length < 1) throw new GeneralSecurityException("short");
        byte[] out = new byte[encrypted.length - 1];
        System.arraycopy(encrypted, 1, out, 0, out.length);
        return out;
    }
}
