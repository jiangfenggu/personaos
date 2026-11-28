package com.personaos.security;

import com.personaos.config.PersonaProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 数据库敏感密钥加密服务。
 *
 * <p>AI 中转池需要动态保存第三方 API Key，但不能把明文写进配置或数据库。
 * 本服务使用 {@code personaos.secrets.master-key} 派生 AES-GCM 密钥，负责加密、解密和生成不可逆指纹。</p>
 */
@Service
@RequiredArgsConstructor
public class SecretCryptoService {

    private static final String VERSION = "v1";
    private static final int GCM_TAG_BITS = 128;
    private static final int NONCE_BYTES = 12;

    private final PersonaProperties personaProperties;
    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * 加密敏感文本。
     *
     * @param plaintext 明文
     * @return 带版本号、nonce 和密文的字符串
     */
    public String encrypt(String plaintext) {
        if (!StringUtils.hasText(plaintext)) {
            throw new IllegalArgumentException("待加密文本不能为空");
        }
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            secureRandom.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keySpec(), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return VERSION + ":"
                    + Base64.getEncoder().encodeToString(nonce) + ":"
                    + Base64.getEncoder().encodeToString(ciphertext);
        } catch (Exception e) {
            throw new IllegalStateException("敏感密钥加密失败", e);
        }
    }

    /**
     * 解密敏感文本。
     *
     * @param encrypted 已加密文本
     * @return 明文
     */
    public String decrypt(String encrypted) {
        if (!StringUtils.hasText(encrypted)) {
            throw new IllegalArgumentException("待解密文本不能为空");
        }
        String[] parts = encrypted.split(":", 3);
        if (parts.length != 3 || !VERSION.equals(parts[0])) {
            throw new IllegalArgumentException("不支持的密文格式");
        }
        try {
            byte[] nonce = Base64.getDecoder().decode(parts[1]);
            byte[] ciphertext = Base64.getDecoder().decode(parts[2]);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keySpec(), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("敏感密钥解密失败", e);
        }
    }

    /**
     * 生成不可逆指纹，用于去重和后台展示。
     *
     * @param value 原始值
     * @return SHA-256 十六进制指纹
     */
    public String fingerprint(String value) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException("指纹原文不能为空");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.trim().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("生成密钥指纹失败", e);
        }
    }
    /**
     * 执行内部方法 keySpec。
     *
     * @return 返回值
     */

    private SecretKeySpec keySpec() {
        String masterKey = personaProperties.getSecrets().getMasterKey();
        if (!StringUtils.hasText(masterKey)) {
            throw new IllegalStateException("未配置 personaos.secrets.master-key，无法加密或解密敏感密钥");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] key = digest.digest(masterKey.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(key, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("派生敏感密钥加密主密钥失败", e);
        }
    }
}
