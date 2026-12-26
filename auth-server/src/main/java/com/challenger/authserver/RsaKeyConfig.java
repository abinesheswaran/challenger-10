package com.challenger.authserver;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 🛂 PASSPORT OFFICE's official seal.
 *
 * Loads the key pair YOU generated (keys/generate-keys.sh) from the .pem files,
 * and wraps it as an RSAKey (a "JWK" = JSON Web Key) that Nimbus can sign with.
 *
 * @Configuration + @Bean = "Spring, call this method once at startup and keep the result as a bean".
 */
@Configuration
public class RsaKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(RsaKeyConfig.class);

    @Bean
    public RSAKey rsaKey(@Value("${auth.keys.private}") Path privatePem,
                         @Value("${auth.keys.public}") Path publicPem) throws Exception {

        RSAPrivateKey privateKey = (RSAPrivateKey) KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(readPem(privatePem)));
        RSAPublicKey publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(readPem(publicPem)));

        RSAKey key = new RSAKey.Builder(publicKey).privateKey(privateKey).build();

        // "kid" (key id): a name for this key. Tokens carry it in their header,
        // so the verifier knows WHICH public key in the JWKS to use (matters during key rotation).
        // Thumbprint = a hash of the public key, so the same key always gets the same kid.
        String kid = thumbprint(key);
        log.info("🔑 [Passport office]  loaded RSA key pair, kid={}", kid);
        return new RSAKey.Builder(publicKey).privateKey(privateKey).keyID(kid).build();
    }

    /** PEM file = "-----BEGIN ...-----" + base64 text + "-----END ...-----". We need the raw bytes. */
    private static byte[] readPem(Path file) throws Exception {
        String base64 = Files.readString(file)
                .replaceAll("-----[A-Z ]+-----", "")   // drop BEGIN/END lines
                .replaceAll("\\s", "");                 // drop newlines
        return Base64.getDecoder().decode(base64);
    }

    private static String thumbprint(RSAKey key) throws JOSEException {
        return key.computeThumbprint().toString();
    }
}
