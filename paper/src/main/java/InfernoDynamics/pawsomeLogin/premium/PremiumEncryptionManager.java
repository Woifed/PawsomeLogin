package InfernoDynamics.pawsomeLogin.premium;

import InfernoDynamics.pawsomeLogin.common.premium.PremiumProvider;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import java.util.logging.Logger;

public class PremiumEncryptionManager {

    private final Logger logger;
    private final KeyPair rsaKeyPair;

    public record VerifiedPremium(UUID mojangUUID, String username) {}

    public PremiumEncryptionManager(Logger logger) throws NoSuchAlgorithmException {
        this.logger = logger;
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        this.rsaKeyPair = keyGen.generateKeyPair();
        logger.info("Сгенерирована пара RSA-ключей для проверки премиум-аккаунтов");
    }

    public byte[] generateVerifyToken() {
        byte[] token = new byte[4];
        new java.security.SecureRandom().nextBytes(token);
        return token;
    }

    public byte[] getEncodedPublicKey() {
        return rsaKeyPair.getPublic().getEncoded();
    }

    public java.security.PrivateKey getPrivateKey() {
        return rsaKeyPair.getPrivate();
    }

    public byte[] decryptRSA(byte[] encrypted) throws Exception {
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.DECRYPT_MODE, rsaKeyPair.getPrivate());
        return cipher.doFinal(encrypted);
    }

    public Cipher createAESCipher(byte[] sharedSecret, boolean encrypt) throws Exception {
        SecretKeySpec keySpec = new SecretKeySpec(sharedSecret, "AES");
        IvParameterSpec ivSpec = new IvParameterSpec(sharedSecret);
        Cipher cipher = Cipher.getInstance("AES/CFB8/NoPadding");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, keySpec, ivSpec);
        return cipher;
    }

    public String computeServerHash(byte[] sharedSecret) throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        digest.update("".getBytes(StandardCharsets.UTF_8));
        digest.update(sharedSecret);
        digest.update(rsaKeyPair.getPublic().getEncoded());
        byte[] hash = digest.digest();
        return new BigInteger(hash).toString(16);
    }

    public VerifiedPremium hasJoined(String username, String serverHash, String ip) {
        try {
            StringBuilder urlStr = new StringBuilder("https://sessionserver.mojang.com/session/minecraft/hasJoined?username=")
                    .append(URLEncoder.encode(username, StandardCharsets.UTF_8))
                    .append("&serverId=")
                    .append(URLEncoder.encode(serverHash, StandardCharsets.UTF_8));
            if (ip != null && !ip.isEmpty()) {
                urlStr.append("&ip=").append(URLEncoder.encode(ip, StandardCharsets.UTF_8));
            }

            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr.toString()).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);

            if (conn.getResponseCode() == 200) {
                JsonObject data = JsonParser.parseReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)).getAsJsonObject();

                String id = data.get("id").getAsString();
                String name = data.get("name").getAsString();
                UUID uuid = PremiumProvider.fromUnDashedUUID(id);
                return new VerifiedPremium(uuid, name);
            }
        } catch (Exception e) {
            logger.warning("Не удалось проверить сессию Mojang для " + username + ": " + e.getMessage());
        }
        return null;
    }
}
