package es.kbretro.mardestrella.patcher;

import com.android.apksig.ApkSigner;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.List;

/** Firma el APK parcheado con APK Signature Scheme v2 y v3 usando com.android.apksig.ApkSigner. */
public final class ApkSignerRunner {
    private static final String ALIAS = "mardestrella";
    private static final char[] PASS = "mardestrella".toCharArray();

    private ApkSignerRunner() {}

    public static void sign(File alignedInput, File signedOutput, byte[] p12Bytes) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (ByteArrayInputStream bis = new ByteArrayInputStream(p12Bytes)) {
            ks.load(bis, PASS);
        }
        PrivateKey key = (PrivateKey) ks.getKey(ALIAS, PASS);
        Certificate cert = ks.getCertificate(ALIAS);
        if (key == null || !(cert instanceof X509Certificate)) {
            throw new IllegalStateException("Keystore inválido para firma de Mardestrella");
        }
        List<X509Certificate> chain = Collections.singletonList((X509Certificate) cert);
        ApkSigner.SignerConfig signer = new ApkSigner.SignerConfig.Builder(ALIAS, key, chain).build();

        new ApkSigner.Builder(Collections.singletonList(signer))
                .setInputApk(alignedInput)
                .setOutputApk(signedOutput)
                .setMinSdkVersion(28)
                .setV1SigningEnabled(false)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setAlignmentPreserved(true)
                .setLibraryPageAlignmentBytes(16384)
                .setCreatedBy("Mardestrella Patcher")
                .build()
                .sign();
    }
}
