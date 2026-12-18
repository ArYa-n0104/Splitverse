package app.splitmint.security;

import app.splitmint.common.Tokens;
import app.splitmint.config.AppProperties;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** AES-256-GCM for small secrets at rest (TOTP seeds). Output: base64(iv || ciphertext+tag). */
@Component
public class CryptoBox {
    private static final Logger log = LoggerFactory.getLogger(CryptoBox.class);
    private static final int IV_BYTES = 12, TAG_BITS = 128;
    private final SecretKey key;

    public CryptoBox(AppProperties props) {
        byte[] raw;
        if (props.encryptionKey() == null || props.encryptionKey().isBlank()) {
            if (!props.devMode())
                throw new IllegalStateException("APP_ENCRYPTION_KEY must be set (32 random bytes, base64). Run scripts/make-env.sh.");
            log.warn("APP_ENCRYPTION_KEY not set: using a throwaway key (DEV_MODE). 2FA secrets will not survive a restart.");
            raw = Tokens.randomBytes(32);
        } else {
            raw = Base64.getDecoder().decode(props.encryptionKey().trim());
        }
        if (raw.length != 32) throw new IllegalStateException("APP_ENCRYPTION_KEY must decode to exactly 32 bytes");
        this.key = new SecretKeySpec(raw, "AES");
    }

    public String encrypt(String plain) {
        try {
            byte[] iv = Tokens.randomBytes(IV_BYTES);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct).array());
        } catch (Exception e) {
            throw new IllegalStateException("encryption failed", e);
        }
    }

    public String decrypt(String box) {
        try {
            byte[] all = Base64.getDecoder().decode(box);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            return new String(c.doFinal(all, IV_BYTES, all.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("decryption failed", e);
        }
    }
}
