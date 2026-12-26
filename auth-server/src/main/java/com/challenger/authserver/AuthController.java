package com.challenger.authserver;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Date;
import java.util.Map;

/**
 * 🛂 PASSPORT OFFICE (dummy auth server). NO real login, NO passwords: learning only.
 *
 *   POST /token                  -> issues a passport (JWT) signed with the PRIVATE key
 *   GET  /.well-known/jwks.json  -> shows the PUBLIC key, so airports (our URL shortener)
 *                                   can check that passports are genuine
 *
 * Real-world equivalents: Keycloak, Okta, Auth0, Salesforce Identity... they expose the same JWKS idea.
 */
@RestController
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final RSAKey rsaKey;
    private final String issuer;

    public AuthController(RSAKey rsaKey, @Value("${auth.issuer}") String issuer) {
        this.rsaKey = rsaKey;
        this.issuer = issuer;
    }

    record TokenRequest(String username) {}
    record TokenResponse(String access_token, String token_type, long expires_in) {}

    /** Issue a JWT for any username (dummy: no password check). */
    @PostMapping("/token")
    public TokenResponse token(@RequestBody TokenRequest request) throws JOSEException {
        Instant now = Instant.now();
        long ttlSeconds = 3600;   // valid for 1 hour

        // CLAIMS = what the passport says about you
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)                         // "iss": who issued it
                .subject(request.username())            // "sub": who it belongs to
                .issueTime(Date.from(now))              // "iat"
                .expirationTime(Date.from(now.plusSeconds(ttlSeconds)))  // "exp"
                .claim("scope", "url:read url:write")   // what you're allowed to do (used later)
                .build();

        // HEADER = how it's signed (RS256) + which key (kid)
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(rsaKey.getKeyID()).build();

        // SIGN with the PRIVATE key
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(rsaKey));

        log.info("🛂 [Passport office]  issued token for '{}'", request.username());
        return new TokenResponse(jwt.serialize(), "Bearer", ttlSeconds);
    }

    /** Publish ONLY the public part of the key. */
    @GetMapping("/.well-known/jwks.json")
    public Map<String, Object> jwks() {
        log.info("🔑 [Passport office]  someone downloaded our public key (JWKS)");
        return new JWKSet(rsaKey.toPublicJWK()).toJSONObject();   // toPublicJWK() strips the private part
    }
}
