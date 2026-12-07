package br.com.auditpay.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * Tokens JWT HS256 reais para os testes de integração: passam pelo mesmo decodificador da aplicação (assinatura,
 * emissor e validade), sem atalhos. A chave e o emissor são os de {@code src/test/resources/config}.
 */
public final class TestJwts {

    public static final String SECRET = "test-only-secret-for-auditpay-tokens-0123456789";
    public static final String ISSUER = "auditpay-test";
    public static final String ANALYST = "analista-maria";
    public static final String ALL_SCOPES =
            "transactions:write transactions:read transactions:review transactions:audit metrics:read";

    private TestJwts() {
    }

    /** Token válido por 1 hora, assinado com a chave dos testes. */
    public static String token(String subject, String scopes) {
        return sign(claims(subject, scopes).build(), SECRET);
    }

    /** Claims de um token válido, para os testes que querem estragar um deles (emissor, validade...). */
    public static JWTClaimsSet.Builder claims(String subject, String scopes) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .subject(subject)
                .issuer(ISSUER)
                .claim("scope", scopes)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(Duration.ofHours(1))));
    }

    public static String sign(JWTClaimsSet claims, String secret) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
