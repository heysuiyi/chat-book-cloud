package com.putl.agentservice.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** 配置值的认证加密边界。密钥文件由部署侧挂载，一个 key ID 对应一个固定的 32 字节密钥。 */
@Component
public class ConfigEncryption {

    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final int FORMAT = 1;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, SecretKey> keys = new ConcurrentHashMap<>();
    private final String directory;
    private final String activeKeyId;

    public ConfigEncryption(@Value("${SYSTEM_CONFIG_KEY_DIRECTORY:}") String directory,
                            @Value("${SYSTEM_CONFIG_ACTIVE_KEY_ID:}") String activeKeyId) {
        this.directory = directory;
        this.activeKeyId = activeKeyId;
    }

    /** 以新 nonce 加密配置值，并将密文绑定到配置名、类型、版本和密钥标识。 */
    public EncryptedValue encrypt(String namespace, String name, String type, long version, String value) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        try {
            byte[] ciphertext = transform(Cipher.ENCRYPT_MODE, namespace, name, type, version,
                    activeKeyId, FORMAT, nonce, data);
            return new EncryptedValue(ciphertext, nonce, activeKeyId, FORMAT);
        } finally {
            Arrays.fill(data, (byte) 0);
        }
    }

    /** 验证配置行身份并解密，缺少密钥、版本不支持或密文被篡改时中止读取。 */
    public String decrypt(String namespace, String name, String type, long version, EncryptedValue value) {
        byte[] result = transform(Cipher.DECRYPT_MODE, namespace, name, type, version,
                value.keyId(), value.cryptoVersion(), value.nonce(), value.ciphertext());
        try {
            return new String(result, StandardCharsets.UTF_8);
        } finally {
            Arrays.fill(result, (byte) 0);
        }
    }

    private byte[] transform(int mode, String namespace, String name, String type, long version,
                             String keyId, int format, byte[] nonce, byte[] input) {
        if (format != FORMAT || nonce == null || nonce.length != 12 || keyId == null
                || !KEY_ID.matcher(keyId).matches() || directory.isBlank()) {
            throw new IllegalStateException("系统配置加密密钥或格式不可用");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, keys.computeIfAbsent(keyId, this::loadKey), new GCMParameterSpec(128, nonce));
            String aad = String.join("\n", namespace, name, type, Long.toString(version), keyId, Integer.toString(format));
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException("系统配置加密或完整性校验失败");
        }
    }

    private SecretKey loadKey(String id) {
        byte[] decoded = null;
        try {
            decoded = Base64.getDecoder().decode(Files.readString(Path.of(directory).resolve(id + ".key")).strip());
            if (decoded.length != 32) throw new IllegalArgumentException();
            return new SecretKeySpec(decoded, "AES");
        } catch (java.io.IOException | IllegalArgumentException ex) {
            throw new IllegalStateException("无法加载系统配置加密密钥");
        } finally {
            if (decoded != null) Arrays.fill(decoded, (byte) 0);
        }
    }

    /** 数据库可持久化的 GCM 加密信封，认证标签由 JCA 附在密文末尾。 */
    public record EncryptedValue(byte[] ciphertext, byte[] nonce, String keyId, int cryptoVersion) {}
}
