package io.disputeiq.gateway.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.disputeiq.platform.idempotency.IdempotencyStore;
import io.disputeiq.platform.idempotency.InMemoryIdempotencyStore;
import io.disputeiq.platform.ratelimit.TenantRateLimiter;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/** Configures stateless OAuth2 JWT verification, tenant scope binding, and rate limiting. */
@Configuration
public class GatewaySecurityConfig {

    private static final String ALPHA_TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String BETA_TENANT = "22222222-2222-2222-2222-222222222222";
    private static final String QA_E2E_TENANT = "33333333-3333-3333-3333-333333333333";

    @Bean
    public IdempotencyStore idempotencyStore(Clock clock) {
        return new InMemoryIdempotencyStore(clock);
    }

    @Bean
    public TenantRateLimiter tenantRateLimiter() {
        return new TenantRateLimiter();
    }

    @Bean
    public JwtDecoder jwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwkSetUri,
            TemplateConfig.ServiceProperties serviceProperties) {
        NimbusJwtDecoder remoteDecoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
        if (!"local".equalsIgnoreCase(serviceProperties.environment())) {
            return remoteDecoder;
        }
        return token ->
                switch (token) {
                    case "dev-token-alpha" ->
                            buildLocalJwt(
                                    token,
                                    "analyst.alpha@issuer-alpha.example",
                                    ALPHA_TENANT,
                                    List.of("TEAM_LEAD", "DISPUTE_ANALYST"));
                    case "dev-token-alpha-analyst" ->
                            buildLocalJwt(
                                    token,
                                    "analyst.junior@issuer-alpha.example",
                                    ALPHA_TENANT,
                                    List.of("DISPUTE_ANALYST"));
                    case "dev-token-beta" ->
                            buildLocalJwt(
                                    token,
                                    "analyst.beta@acquirer-beta.example",
                                    BETA_TENANT,
                                    List.of("TEAM_LEAD", "DISPUTE_ANALYST"));
                    case "dev-token-beta-analyst" ->
                            buildLocalJwt(
                                    token,
                                    "analyst.junior@acquirer-beta.example",
                                    BETA_TENANT,
                                    List.of("DISPUTE_ANALYST"));
                    case "dev-token-simulator" ->
                            buildLocalJwt(
                                    token,
                                    "network-simulator@issuer-alpha.example",
                                    ALPHA_TENANT,
                                    List.of("PLATFORM_OPERATOR", "TEAM_LEAD", "DISPUTE_ANALYST"));
                    case "dev-token-e2e" ->
                            buildLocalJwt(
                                    token,
                                    "qa.e2e@sandbox-e2e.example",
                                    QA_E2E_TENANT,
                                    List.of("PLATFORM_OPERATOR", "TEAM_LEAD", "DISPUTE_ANALYST"));
                    default -> remoteDecoder.decode(token);
                };
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            ObjectMapper objectMapper,
            TenantRateLimiter rateLimiter,
            GatewayProperties properties,
            Clock clock)
            throws Exception {
        JwtTenantContextFilter tenantFilter = new JwtTenantContextFilter(objectMapper);
        TenantRateLimitFilter rateLimitFilter =
                new TenantRateLimitFilter(
                        rateLimiter, properties.rateLimitPerMinute(), clock, objectMapper);

        return http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers("/actuator/health/**", "/api/v1/system/info")
                                        .permitAll()
                                        .requestMatchers("/api/v1/**")
                                        .authenticated()
                                        .anyRequest()
                                        .denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .addFilterAfter(tenantFilter, BearerTokenAuthenticationFilter.class)
                .addFilterAfter(rateLimitFilter, JwtTenantContextFilter.class)
                .build();
    }

    private static Jwt buildLocalJwt(
            String tokenValue, String subject, String tenantId, List<String> roles) {
        return Jwt.withTokenValue(tokenValue)
                .header("alg", "none")
                .subject(subject)
                .claims(
                        claims ->
                                claims.putAll(
                                        Map.of(
                                                "tenant_id",
                                                tenantId,
                                                "realm_access",
                                                Map.of("roles", List.copyOf(roles)))))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
    }
}
