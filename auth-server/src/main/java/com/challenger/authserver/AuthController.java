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

@RestController
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private static final long TOKEN_TTL_SECONDS = 3600;

    private final RSAKey rsaKey;
    private final String issuer;

    public AuthController(RSAKey rsaKey, @Value("${auth.issuer}") String issuer) {
        this.rsaKey = rsaKey;
        this.issuer = issuer;
    }

    record TokenRequest(String username) {}
    record TokenResponse(String access_token, String token_type, long expires_in) {}

    @PostMapping("/token")
    public TokenResponse token(@RequestBody TokenRequest request) throws JOSEException {
        Instant now = Instant.now();

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(request.username())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(TOKEN_TTL_SECONDS)))
                .claim("scope", "url:read url:write")
                .build();

        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(rsaKey.getKeyID()).build();

        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(rsaKey));

        log.info("🛂 [Passport office]  issued token for '{}'", request.username());
        return new TokenResponse(jwt.serialize(), "Bearer", TOKEN_TTL_SECONDS);
    }

    @GetMapping("/.well-known/jwks.json")
    public Map<String, Object> jwks() {
        log.info("🔑 [Passport office]  someone downloaded our public key (JWKS)");
        return new JWKSet(rsaKey.toPublicJWK()).toJSONObject();
    }
}
