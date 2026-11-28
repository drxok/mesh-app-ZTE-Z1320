package com.drxok.meshzte.core;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Reproduz a criptografia da interface web do ZTE Z1320:
 * - login: sha256(senha + login_token)
 * - header "Check": RSA-PKCS1(sha256(corpo do POST)) em base64 (JSEncrypt)
 * - campos com encode="1": AES-256-CBC (CryptoJS, ZeroPadding),
 *   chave = sha256(key), iv = sha256(iv)[0..16]
 */
public final class Crypto {

    /** Chave pública que vem na página do Z1320 (usada se não achar outra na página). */
    public static final String DEFAULT_PUBKEY =
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAodPTerkUVCYmv28SOfRV"
            + "7UKHVujx/HjCUTAWy9l0L5H0JV0LfDudTdMNPEKloZsNam3YrtEnq6jqMLJV4ASb"
            + "1d6axmIgJ636wyTUS99gj4BKs6bQSTUSE8h/QkUYv4gEIt3saMS0pZpd90y6+B/9"
            + "hZxZE/RKU8e+zgRqp1/762TB7vcjtjOwXRDEL0w71Jk9i8VUQ59MR1Uj5E8X3WIc"
            + "fYSK5RWBkMhfaTRM6ozS9Bqhi40xlSOb3GBxCmliCifOJNLoO9kFoWgAIw5hkSIb"
            + "GH+4Csop9Uy8VvmmB+B3ubFLN35qIa5OG5+SDXn4L7FeAA5lRiGxRi8tsWrtew8w"
            + "nwIDAQAB";

    private static final SecureRandom RNG = new SecureRandom();

    private Crypto() {}

    public static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static String sha256Hex(String s) {
        byte[] d = sha256(s);
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    /** Equivalente ao JSEncrypt.encrypt(): RSA PKCS#1 v1.5, saída base64. */
    public static String rsaEncrypt(String pubKeyB64, String data) {
        try {
            String clean = pubKeyB64.replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replace("\\n", "").replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(clean);
            PublicKey pk = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            c.init(Cipher.ENCRYPT_MODE, pk);
            return Base64.getEncoder().encodeToString(c.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException("Falha no RSA: " + e.getMessage(), e);
        }
    }

    private static Cipher aes(int mode, String key, String iv) throws Exception {
        byte[] k = sha256(key);
        byte[] v = Arrays.copyOf(sha256(iv), 16);
        Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
        c.init(mode, new SecretKeySpec(k, "AES"), new IvParameterSpec(v));
        return c;
    }

    /** encodePara() da página. */
    public static String encodePara(String data, String key, String iv) {
        try {
            byte[] raw = data.getBytes(StandardCharsets.UTF_8);
            // CryptoJS ZeroPadding: completa até múltiplo de 16 (vazio vira 16 zeros)
            int rem = raw.length % 16;
            int padded = raw.length + (rem == 0 ? (raw.length == 0 ? 16 : 0) : 16 - rem);
            byte[] buf = Arrays.copyOf(raw, padded);
            return Base64.getEncoder().encodeToString(aes(Cipher.ENCRYPT_MODE, key, iv).doFinal(buf));
        } catch (Exception e) {
            throw new RuntimeException("Falha ao criptografar: " + e.getMessage(), e);
        }
    }

    /** decodePara() da página. Devolve null se não der para decodificar. */
    public static String decodePara(String b64, String key, String iv) {
        if (b64 == null || b64.isEmpty()) return "";
        try {
            byte[] out = aes(Cipher.DECRYPT_MODE, key, iv).doFinal(Base64.getDecoder().decode(b64));
            int n = out.length;
            while (n > 0 && out[n - 1] == 0) n--;
            return new String(out, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /** randomNum(16) da página. */
    public static String randomDigits(int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(RNG.nextInt(10));
        return sb.toString();
    }

    public static String reverse(String s) {
        return new StringBuilder(s).reverse().toString();
    }
}
