package br.com.auditpay.infrastructure.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

import static br.com.auditpay.infrastructure.security.Scopes.authority;

/**
 * API sem estado protegida por tokens JWT (OAuth2 Resource Server), com um escopo por tipo de operação.
 * <p>
 * Abertos: health do Actuator (probes) e a documentação (Swagger UI e OpenAPI). Todo o resto exige token; sem
 * token ou com token inválido → 401, com token sem o escopo → 403, ambos em RFC 7807.
 */
@Configuration
@EnableConfigurationProperties(JwtSecurityProperties.class)
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
    private static final int MIN_HMAC_SECRET_BYTES = 32;
    private static final String TRANSACTIONS = "/api/v1/transactions";

    @Bean
    public SecurityFilterChain apiSecurity(HttpSecurity http, ProblemDetailsSecurityHandlers problemHandlers)
            throws Exception {
        http
                // Sem sessão nem cookies: o token vai em cada requisição, então não há CSRF a proteger
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**")
                        .permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/actuator/**").hasAuthority(authority(Scopes.METRICS))
                        .requestMatchers(HttpMethod.POST, TRANSACTIONS).hasAuthority(authority(Scopes.WRITE))
                        .requestMatchers(HttpMethod.POST, TRANSACTIONS + "/*/review")
                        .hasAuthority(authority(Scopes.REVIEW))
                        .requestMatchers(HttpMethod.GET, TRANSACTIONS + "/*/audit").hasAuthority(authority(Scopes.AUDIT))
                        .requestMatchers(HttpMethod.GET, TRANSACTIONS, TRANSACTIONS + "/*")
                        .hasAuthority(authority(Scopes.READ))
                        // Rotas e métodos não mapeados: exigem token e então respondem 404/405 normalmente
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(Customizer.withDefaults())
                        .authenticationEntryPoint(problemHandlers)
                        .accessDeniedHandler(problemHandlers))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(problemHandlers)
                        .accessDeniedHandler(problemHandlers));
        return http.build();
    }

    @Bean
    public JwtDecoder jwtDecoder(JwtSecurityProperties properties) {
        if (hasText(properties.issuerUri())) {
            log.info("JWT validation: OIDC issuer {}", properties.issuerUri());
            // Carregado na primeira requisição: a aplicação sobe mesmo com o provedor fora do ar
            return new SupplierJwtDecoder(() -> JwtDecoders.fromIssuerLocation(properties.issuerUri()));
        }
        if (hasText(properties.hmacSecret())) {
            byte[] secret = properties.hmacSecret().getBytes(StandardCharsets.UTF_8);
            if (secret.length < MIN_HMAC_SECRET_BYTES) {
                throw new IllegalStateException("auditpay.security.jwt.hmac-secret must have at least "
                        + MIN_HMAC_SECRET_BYTES + " bytes");
            }
            log.warn("JWT validation: shared HMAC secret (HS256). Use an OIDC issuer (JWT_ISSUER_URI) in production");
            NimbusJwtDecoder decoder = NimbusJwtDecoder
                    .withSecretKey(new SecretKeySpec(secret, "HmacSHA256"))
                    .macAlgorithm(MacAlgorithm.HS256)
                    .build();
            decoder.setJwtValidator(hmacTokenValidator(properties.issuer()));
            return decoder;
        }
        throw new IllegalStateException("No JWT validation configured: set JWT_ISSUER_URI (OIDC provider) "
                + "or AUDITPAY_JWT_SECRET (HS256, at least " + MIN_HMAC_SECRET_BYTES + " bytes)");
    }

    /** Validade ({@code exp}/{@code nbf}), emissor exato e um {@code sub} presente (quem fez a operação). */
    private static OAuth2TokenValidator<Jwt> hmacTokenValidator(String issuer) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<String>(JwtClaimNames.SUB, SecurityConfig::hasText));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
