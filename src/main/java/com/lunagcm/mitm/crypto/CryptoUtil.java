package com.lunagcm.mitm.crypto;

import com.lunagcm.mitm.config.ProxyConfig;
import com.lunagcm.mitm.http.objects.QueryCurRegionRspJson;
import com.lunagcm.mitm.utils.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.nio.file.Files;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

public final class CryptoUtil {
    private static final Logger LOGGER = LoggerFactory.getLogger(CryptoUtil.class);
    private static final SecureRandom secureRandom = new SecureRandom();

    public static byte[] DISPATCH_KEY;
    public static byte[] DISPATCH_SEED;

    public static byte[] ENCRYPT_KEY;
    public static long ENCRYPT_SEED = Long.parseUnsignedLong("11468049314633205968"); // Not used directly in new key gen
    public static byte[] ENCRYPT_SEED_BUFFER = new byte[0];

    public static Map<Integer, PrivateKey> KEY_ID_PRIVATE_KEYS = new HashMap<>(); // For decrypting serverRandKey
    public static PublicKey SERVER_SIGNING_PUBLIC_KEY; // For verifying server's signature

    public static PrivateKey CUR_SIGNING_KEY;
    public static Map<Integer, PublicKey> ENCRYPTION_KEYS = new HashMap<>();

    public static void loadKeys() {
        DISPATCH_KEY = FileUtils.readResource(ProxyConfig.KEY_PATH_DISPATCH_KEY);
        DISPATCH_SEED = FileUtils.readResource(ProxyConfig.KEY_PATH_DISPATCH_SEED);

        ENCRYPT_KEY = FileUtils.readResource(ProxyConfig.KEY_PATH_ENCRYPT_KEY);
        ENCRYPT_SEED_BUFFER = FileUtils.readResource(ProxyConfig.KEY_PATH_ENCRYPT_SEED_BUFFER);

        // Debug key loading
        LOGGER.info("Loaded keys - DISPATCH_KEY: {} bytes, ENCRYPT_KEY: {} bytes",
                   DISPATCH_KEY.length, ENCRYPT_KEY.length);

        try {
            // Load and parse PKCS#8 PEM private key
            String signingKeyPEM = new String(FileUtils.readResource(ProxyConfig.KEY_PATH_SIGNING_KEY))
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s", "");
            byte[] signingKeyBytes = Base64.decode(signingKeyPEM);
            CUR_SIGNING_KEY = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(signingKeyBytes));

            // Load Game Keys (Public) - only PEM format
            Pattern publicKeyPattern = Pattern.compile("game_key_([0-9]*)_public\\.pem");
            for (Path path : FileUtils.getPathsFromResource(ProxyConfig.KEY_PATH_GAME_KEYS_DIR).toList()) {
                if (path.toString().contains("game_key_") && path.toString().endsWith("_public.pem")) {
                    var m = publicKeyPattern.matcher(path.getFileName().toString());
                    if (m.matches()) {
                        String pemContent = new String(FileUtils.read(path));
                        // Parse PKCS#8 PEM public key
                        String publicKeyPEM = pemContent
                                .replace("-----BEGIN PUBLIC KEY-----", "")
                                .replace("-----END PUBLIC KEY-----", "")
                                .replaceAll("\\s", "");
                        byte[] encoded = Base64.decode(publicKeyPEM);
                        X509EncodedKeySpec keySpec = new X509EncodedKeySpec(encoded);
                        PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(keySpec);
                        ENCRYPTION_KEYS.put(Integer.valueOf(m.group(1)), publicKey);
                    }
                }
            }
            // Load Game Keys (Private) for MITM to decrypt serverRandKey
            Pattern privateKeyPattern = Pattern.compile("game_key_([0-9]*)_private\\.pem");
            for (Path path : FileUtils.getPathsFromResource(ProxyConfig.KEY_PATH_GAME_KEYS_DIR).toList()) {
                if (path.toString().contains("game_key_") && path.toString().endsWith("_private.pem")) {
                    var m = privateKeyPattern.matcher(path.getFileName().toString());
                    if (m.matches()) {
                        String pemContent = new String(FileUtils.read(path));
                        // Parse PKCS#8 PEM private key
                        String privateKeyPEM = pemContent
                                .replace("-----BEGIN PRIVATE KEY-----", "")
                                .replace("-----END PRIVATE KEY-----", "")
                                .replaceAll("\\s", "");
                        byte[] encoded = Base64.decode(privateKeyPEM);
                        PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(encoded);
                        PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(keySpec);
                        KEY_ID_PRIVATE_KEYS.put(Integer.valueOf(m.group(1)), privateKey);
                    }
                }
            }

            // Load Server Signing Public Key using consistent FileUtils method
            String signingPubPEM = new String(FileUtils.readResource("/keys/server_signing_public.pem"))
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s", "");
            X509EncodedKeySpec pubKeySpec = new X509EncodedKeySpec(Base64.decode(signingPubPEM));
            SERVER_SIGNING_PUBLIC_KEY = KeyFactory.getInstance("RSA").generatePublic(pubKeySpec);

            LOGGER.info("Loaded {} public keys and {} private keys", ENCRYPTION_KEYS.size(), KEY_ID_PRIVATE_KEYS.size());

        } catch (Exception e) {
            LOGGER.error("An error occurred while loading keys.", e);
        }
        LOGGER.info("Crypto keys loaded successfully.");
    }

    public static void xor(byte[] packet, byte[] key) {
        try {
            for (int i = 0; i < packet.length; i++) {
                packet[i] ^= key[i % key.length];
            }
        } catch (Exception e) {
            LOGGER.error("Crypto XOR error.", e);
        }
    }

    public static long generateEncryptKeyAndSeed(byte[] encryptKey) {
        long encryptSeed = secureRandom.nextLong(); // Use SecureRandom for initial seed
        return generateEncryptKeyAndSeed(encryptKey, encryptSeed);
    }

    // Overload to allow setting a specific seed (crucial for MITM)
    public static long generateEncryptKeyAndSeed(byte[] encryptKey, long initialSeed) {
        var mt = new MersenneTwister64();
        mt.setSeed(initialSeed);
        mt.setSeed(mt.nextLong()); // Double seeding as per server logic
        mt.nextLong(); // Discard one nextLong() as per server logic

        for (int i = 0; i < 4096 >> 3; i++) { // 4096 bytes / 8 bytes per long = 512 longs
            var rand = mt.nextLong();
            encryptKey[i << 3] = (byte) (rand >> 56);
            encryptKey[(i << 3) + 1] = (byte) (rand >> 48);
            encryptKey[(i << 3) + 2] = (byte) (rand >> 40);
            encryptKey[(i << 3) + 3] = (byte) (rand >> 32);
            encryptKey[(i << 3) + 4] = (byte) (rand >> 24);
            encryptKey[(i << 3) + 5] = (byte) (rand >> 16);
            encryptKey[(i << 3) + 6] = (byte) (rand >> 8);
            encryptKey[(i << 3) + 7] = (byte) rand;
        }
        return initialSeed; // Return the initial seed used
    }

    public static long decryptClientRandKey(String clientRandKeyBase64) throws Exception {
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.DECRYPT_MODE, CUR_SIGNING_KEY); // Server uses its private key to decrypt
        byte[] clientSeedEncrypted = Base64.decode(clientRandKeyBase64);
        byte[] clientSeedBytes = cipher.doFinal(clientSeedEncrypted);
        return ByteBuffer.wrap(clientSeedBytes).getLong();
    }

    public static long decryptServerRandKey(String serverRandKeyBase64, int keyId) throws Exception {
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        PrivateKey gamePrivateKey = KEY_ID_PRIVATE_KEYS.get(keyId);
        if (gamePrivateKey == null) {
            throw new Exception("Private key for key_id " + keyId + " not found to decrypt serverRandKey.");
        }
        cipher.init(Cipher.DECRYPT_MODE, gamePrivateKey);
        byte[] serverSeedEncrypted = Base64.decode(serverRandKeyBase64);
        byte[] serverSeedBytes = cipher.doFinal(serverSeedEncrypted);
        return ByteBuffer.wrap(serverSeedBytes).getLong();
    }

    public static boolean verifySignature(byte[] data, String signatureBase64) throws Exception {
        Signature publicSignature = Signature.getInstance("SHA256withRSA");
        if (SERVER_SIGNING_PUBLIC_KEY == null) {
            throw new Exception("Server signing public key not loaded for verification.");
        }
        publicSignature.initVerify(SERVER_SIGNING_PUBLIC_KEY);
        publicSignature.update(data);
        return publicSignature.verify(Base64.decode(signatureBase64));
    }

    /**
     * Encrypts and signs region data similar to server-side implementation
     * @param regionInfo The raw region info bytes to encrypt
     * @param key_id The client's key ID for encryption
     * @return QueryCurRegionRspJson containing encrypted content and signature
     * @throws Exception if encryption or signing fails
     */
    public static QueryCurRegionRspJson encryptAndSignRegionData(byte[] regionInfo, String key_id) throws Exception {
        if (key_id == null) {
            throw new Exception("Key ID was not set");
        }

        PublicKey clientPublicKey = ENCRYPTION_KEYS.get(Integer.valueOf(key_id));
        if (clientPublicKey == null) {
            throw new Exception("Client public key for key_id " + key_id + " not found");
        }

        // RSA encrypt regionInfo in chunks
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, clientPublicKey);

        ByteArrayOutputStream encryptedRegionInfoStream = new ByteArrayOutputStream();

        // RSA chunk size: 256 bytes - 11 bytes padding = 245 bytes
        int chunkSize = 256 - 11;
        int regionInfoLength = regionInfo.length;
        int numChunks = (int) Math.ceil(regionInfoLength / (double) chunkSize);

        LOGGER.debug("Encrypting region info: {} bytes in {} chunks", regionInfoLength, numChunks);

        for (int i = 0; i < numChunks; i++) {
            int start = i * chunkSize;
            int end = Math.min((i + 1) * chunkSize, regionInfoLength);
            byte[] chunk = Arrays.copyOfRange(regionInfo, start, end);
            byte[] encryptedChunk = cipher.doFinal(chunk);
            encryptedRegionInfoStream.write(encryptedChunk);
        }

        // Sign the original regionInfo with server's private key
        Signature privateSignature = Signature.getInstance("SHA256withRSA");
        if (CUR_SIGNING_KEY == null) {
            throw new Exception("Server signing private key not loaded");
        }
        privateSignature.initSign(CUR_SIGNING_KEY);
        privateSignature.update(regionInfo);
        byte[] signatureBytes = privateSignature.sign();

        // Create response object
        QueryCurRegionRspJson response = new QueryCurRegionRspJson();
        response.content = Base64.encode(encryptedRegionInfoStream.toByteArray());
        response.sign = Base64.encode(signatureBytes);

        LOGGER.debug("Generated encrypted region response: content length={}, signature length={}",
                    response.content.length(), response.sign.length());

        return response;
    }

    /**
     * Decrypts region data that was encrypted with RSA
     * @param encryptedContent Base64 encoded encrypted content
     * @param key_id The key ID to use for decryption
     * @return Decrypted region info bytes
     * @throws Exception if decryption fails
     */
    public static byte[] decryptRegionData(String encryptedContent, String key_id) throws Exception {
        if (key_id == null) {
            throw new Exception("Key ID was not set for decryption");
        }

        PrivateKey privateKey = KEY_ID_PRIVATE_KEYS.get(Integer.valueOf(key_id));
        if (privateKey == null) {
            throw new Exception("Private key for key_id " + key_id + " not found for decryption");
        }

        // Decode Base64 content
        byte[] encryptedBytes = Base64.decode(encryptedContent);

        // RSA decrypt in chunks
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.DECRYPT_MODE, privateKey);

        ByteArrayOutputStream decryptedStream = new ByteArrayOutputStream();

        // RSA encrypted chunk size is 256 bytes
        int chunkSize = 256;
        int encryptedLength = encryptedBytes.length;
        int numChunks = (int) Math.ceil(encryptedLength / (double) chunkSize);

        LOGGER.debug("Decrypting region info: {} bytes in {} chunks", encryptedLength, numChunks);

        for (int i = 0; i < numChunks; i++) {
            int start = i * chunkSize;
            int end = Math.min((i + 1) * chunkSize, encryptedLength);
            byte[] encryptedChunk = Arrays.copyOfRange(encryptedBytes, start, end);
            byte[] decryptedChunk = cipher.doFinal(encryptedChunk);
            decryptedStream.write(decryptedChunk);
        }

        byte[] decryptedData = decryptedStream.toByteArray();
        LOGGER.debug("Successfully decrypted {} bytes", decryptedData.length);

        return decryptedData;
    }
}