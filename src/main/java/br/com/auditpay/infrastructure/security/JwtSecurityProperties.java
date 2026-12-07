package br.com.auditpay.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Como os tokens JWT são validados. Exatamente um dos modos precisa estar configurado:
 * <ul>
 *   <li><b>{@code issuer-uri}</b> (produção): um provedor OIDC (Keycloak, Auth0, Entra ID...). As chaves públicas
 *       vêm do próprio provedor, e o {@code iss} do token precisa ser esse endereço.</li>
 *   <li><b>{@code hmac-secret}</b> (desenvolvimento, testes, CI e Docker Compose): tokens HS256 assinados com uma
 *       chave secreta compartilhada de pelo menos 32 bytes, com {@code iss} igual a {@code issuer}. Gere tokens com
 *       {@code scripts/dev-token.sh} ou {@code scripts/dev-token.ps1}.</li>
 * </ul>
 * Se os dois estiverem definidos, vale o {@code issuer-uri}.
 *
 * @param issuerUri  endereço do provedor OIDC
 * @param hmacSecret chave secreta para tokens HS256
 * @param issuer     valor exigido no claim {@code iss} dos tokens HS256
 */
@ConfigurationProperties(prefix = "auditpay.security.jwt")
public record JwtSecurityProperties(String issuerUri, String hmacSecret, String issuer) {

    public JwtSecurityProperties {
        if (issuer == null || issuer.isBlank()) {
            issuer = "auditpay-local";
        }
    }
}
