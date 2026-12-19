import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Diagnostic client for the read-only Realme RUS image configuration endpoint.
 * It reproduces the ECC + AES-GCM envelope used by the original Android app.
 */
public final class RealmeRusProbe {
    private static final String ENDPOINT =
            "https://iot-cn-ota.realme.com/api/common/config/get";
    private static final String SERVER_PUBLIC_KEY =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEybZKYxj9SvlAjwLylCX518ed8VFZjX6N7LYiLQlQzJyQeVWGeXFhmsD05fbYtGATO1wm5CT1DU6HYQIiSEYFPQ==";
    private static final Pattern URL_PATTERN = Pattern.compile("https?://[^\\\"\\s]+", Pattern.CASE_INSENSITIVE);

    private RealmeRusProbe() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: RealmeRusProbe <output-dir> <Bluetooth model name> [...]");
            System.exit(2);
        }

        Path outputDir = Path.of(args[0]);
        Files.createDirectories(outputDir);

        List<String> keys = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            keys.add("rus_img_" + args[i]);
        }
        String json = requestJson(keys);

        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256, new SecureRandom());
        SecretKey aesKey = generator.generateKey();
        String aesKeyHex = toHex(aesKey.getEncoded());
        String secureKey = encryptKeyWithEcies(aesKeyHex);
        String encryptedRequest = encryptAesGcm(json, aesKey.getEncoded());

        HttpRequest request = HttpRequest.newBuilder(URI.create(ENDPOINT))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Secure", "ECC")
                .header("SecureKey", secureKey)
                .header("client", "androidcn")
                .header("region", "CN")
                .POST(HttpRequest.BodyPublishers.ofString(encryptedRequest))
                .build();
        HttpResponse<String> response = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build()
                .send(request, HttpResponse.BodyHandlers.ofString());

        System.out.println("HTTP " + response.statusCode());
        System.out.println("Secure: " + response.headers().firstValue("Secure").orElse("<none>"));
        String body = response.body();
        String decoded = body.startsWith("{") ? body : decryptAesGcm(body, aesKey.getEncoded());
        Path responseFile = outputDir.resolve("rus-response.json");
        Files.writeString(responseFile, decoded, StandardCharsets.UTF_8);
        System.out.println("Response: " + responseFile.toAbsolutePath());

        Matcher matcher = URL_PATTERN.matcher(decoded.replace("\\/", "/"));
        int urlCount = 0;
        while (matcher.find()) {
            System.out.println("URL " + (++urlCount) + ": " + matcher.group());
        }
        System.out.println("URLs: " + urlCount);
    }

    private static String requestJson(List<String> keys) {
        StringBuilder result = new StringBuilder("{\"typeList\":[");
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) result.append(',');
            result.append('\"').append(keys.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append('\"');
        }
        return result.append("],\"queryType\":1}").toString();
    }

    private static String encryptKeyWithEcies(String keyHex) throws Exception {
        byte[] encoded = Base64.getDecoder().decode(SERVER_PUBLIC_KEY);
        ECPublicKey publicKey = (ECPublicKey) KeyFactory
                .getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(encoded));
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(publicKey.getParams(), new SecureRandom());
        KeyPair ephemeral = generator.generateKeyPair();

        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(ephemeral.getPrivate());
        agreement.doPhase(publicKey, true);
        byte[] sharedSecret = agreement.generateSecret();
        byte[] ephemeralPoint = encodeUncompressed((ECPublicKey) ephemeral.getPublic());

        byte[] plaintext = keyHex.getBytes(StandardCharsets.UTF_8);
        byte[] seed = concat(ephemeralPoint, sharedSecret);
        byte[] derived = kdf2Sha1(seed, 16 + plaintext.length);
        byte[] ciphertext = new byte[plaintext.length];
        for (int i = 0; i < plaintext.length; i++) {
            ciphertext[i] = (byte) (plaintext[i] ^ derived[16 + i]);
        }

        Mac hmac = Mac.getInstance("HmacSHA1");
        hmac.init(new SecretKeySpec(derived, 0, 16, "HmacSHA1"));
        hmac.update(ciphertext);
        hmac.update(new byte[8]);
        return Base64.getEncoder().encodeToString(concat(ephemeralPoint, ciphertext, hmac.doFinal()));
    }

    private static byte[] encodeUncompressed(ECPublicKey publicKey) {
        int coordinateBytes = (publicKey.getParams().getCurve().getField().getFieldSize() + 7) / 8;
        byte[] x = unsignedFixed(publicKey.getW().getAffineX().toByteArray(), coordinateBytes);
        byte[] y = unsignedFixed(publicKey.getW().getAffineY().toByteArray(), coordinateBytes);
        ByteBuffer encoded = ByteBuffer.allocate(1 + coordinateBytes * 2);
        encoded.put((byte) 0x04).put(x).put(y);
        return encoded.array();
    }

    private static byte[] unsignedFixed(byte[] value, int size) {
        byte[] result = new byte[size];
        int sourceOffset = Math.max(0, value.length - size);
        int copyLength = Math.min(value.length, size);
        System.arraycopy(value, sourceOffset, result, size - copyLength, copyLength);
        return result;
    }

    private static byte[] kdf2Sha1(byte[] seed, int outputLength) throws Exception {
        byte[] result = new byte[outputLength];
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-1");
        int offset = 0;
        int counter = 1;
        while (offset < outputLength) {
            digest.update(seed);
            digest.update(ByteBuffer.allocate(4).putInt(counter++).array());
            byte[] block = digest.digest();
            int copyLength = Math.min(block.length, outputLength - offset);
            System.arraycopy(block, 0, result, offset, copyLength);
            offset += copyLength;
        }
        return result;
    }

    private static byte[] concat(byte[]... arrays) {
        int size = 0;
        for (byte[] array : arrays) size += array.length;
        byte[] result = new byte[size];
        int offset = 0;
        for (byte[] array : arrays) {
            System.arraycopy(array, 0, result, offset, array.length);
            offset += array.length;
        }
        return result;
    }

    private static String encryptAesGcm(String plaintext, byte[] key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        byte[] iv = cipher.getIV();
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        ByteBuffer envelope = ByteBuffer.allocate(1 + iv.length + ciphertext.length);
        envelope.put((byte) iv.length).put(iv).put(ciphertext);
        return toHex(envelope.array());
    }

    private static String decryptAesGcm(String encryptedHex, byte[] key) throws Exception {
        ByteBuffer envelope = ByteBuffer.wrap(fromHex(encryptedHex.trim()));
        int ivLength = Byte.toUnsignedInt(envelope.get());
        byte[] iv = new byte[ivLength];
        envelope.get(iv);
        byte[] ciphertext = new byte[envelope.remaining()];
        envelope.get(ciphertext);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
    }

    private static String toHex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(String.format("%02X", value));
        return result.toString();
    }

    private static byte[] fromHex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) {
            int offset = i * 2;
            result[i] = (byte) Integer.parseInt(value.substring(offset, offset + 2), 16);
        }
        return result;
    }
}
