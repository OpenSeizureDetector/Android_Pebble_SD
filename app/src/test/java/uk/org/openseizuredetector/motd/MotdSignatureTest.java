package uk.org.openseizuredetector.motd;

import static org.junit.Assert.*;

import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

public class MotdSignatureTest {
    static KeyPair sKeys;
    static KeyPair sOtherKeys;

    @BeforeClass
    public static void makeKeys() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        sKeys = g.generateKeyPair();
        sOtherKeys = g.generateKeyPair();
    }

    static String pub(KeyPair k) {
        return Base64.getEncoder().encodeToString(k.getPublic().getEncoded());
    }

    static String sign(KeyPair k, byte[] data) throws Exception {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(k.getPrivate());
        s.update(data);
        return Base64.getEncoder().encodeToString(s.sign());
    }

    private static final byte[] DATA = "{\"schema\":1,\"messages\":[]}".getBytes(StandardCharsets.UTF_8);

    @Test
    public void validSignatureVerifies() throws Exception {
        assertTrue(MotdSignature.verify(DATA, sign(sKeys, DATA), pub(sKeys)));
    }

    @Test
    public void trailingNewlinesAndWrappedBase64AreTolerated() throws Exception {
        String sig = sign(sKeys, DATA);
        String wrapped = sig.substring(0, 20) + "\n" + sig.substring(20) + "\n";
        assertTrue(MotdSignature.verify(DATA, wrapped, pub(sKeys) + "\n"));
    }

    @Test
    public void tamperedDataFails() throws Exception {
        String sig = sign(sKeys, DATA);
        byte[] evil = "{\"schema\":1,\"messages\":[{}]}".getBytes(StandardCharsets.UTF_8);
        assertFalse(MotdSignature.verify(evil, sig, pub(sKeys)));
    }

    @Test
    public void wrongKeyFails() throws Exception {
        assertFalse(MotdSignature.verify(DATA, sign(sKeys, DATA), pub(sOtherKeys)));
    }

    @Test
    public void garbageNeverThrows() throws Exception {
        assertFalse(MotdSignature.verify(DATA, "!!!not base64!!!", pub(sKeys)));
        assertFalse(MotdSignature.verify(DATA, sign(sKeys, DATA), "AAAA"));
        assertFalse(MotdSignature.verify(DATA, sign(sKeys, DATA), ""));
        assertFalse(MotdSignature.verify(DATA, null, pub(sKeys)));
        assertFalse(MotdSignature.verify(null, "AAAA", pub(sKeys)));
    }
}
