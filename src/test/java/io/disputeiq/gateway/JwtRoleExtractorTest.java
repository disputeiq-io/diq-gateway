package io.disputeiq.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.disputeiq.gateway.domain.GatewaySession;
import io.disputeiq.gateway.infrastructure.JwtRoleExtractor;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class JwtRoleExtractorTest {

    @Test
    void extractsAndDeduplicatesRealmAccessAndTopLevelRolesInOrder() {
        Jwt jwt =
                Jwt.withTokenValue("tok")
                        .header("alg", "none")
                        .subject("user-1")
                        .claim(
                                "realm_access",
                                Map.of(
                                        "roles",
                                        Arrays.asList(
                                                " TEAM_LEAD ",
                                                " ",
                                                null,
                                                42,
                                                "DISPUTE_ANALYST",
                                                "TEAM_LEAD")))
                        .claim("roles", Arrays.asList("DISPUTE_ANALYST", "TENANT_ADMIN", "", "  "))
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(60))
                        .build();

        List<String> roles = JwtRoleExtractor.extractRoles(jwt);

        assertThat(roles).containsExactly("TEAM_LEAD", "DISPUTE_ANALYST", "TENANT_ADMIN");
        assertThatThrownBy(() -> roles.add("EXTRA"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void handlesNullJwtAndMalformedClaimTypesSafely() {
        assertThat(JwtRoleExtractor.extractRoles(null)).isEmpty();
        assertThat(JwtRoleExtractor.hasAnyRole(null, Set.of("TEAM_LEAD"))).isFalse();

        Jwt malformedJwt =
                Jwt.withTokenValue("tok")
                        .header("alg", "none")
                        .subject("user-2")
                        .claim("realm_access", "not-a-map")
                        .claim("roles", "not-a-collection")
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(60))
                        .build();
        assertThat(JwtRoleExtractor.extractRoles(malformedJwt)).isEmpty();

        Jwt malformedInnerRoles =
                Jwt.withTokenValue("tok")
                        .header("alg", "none")
                        .subject("user-3")
                        .claim("realm_access", Map.of("roles", "not-a-collection"))
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(60))
                        .build();
        assertThat(JwtRoleExtractor.extractRoles(malformedInnerRoles)).isEmpty();
    }

    @Test
    void hasAnyRoleChecksCaseInsensitively() {
        Jwt jwt =
                Jwt.withTokenValue("tok")
                        .header("alg", "none")
                        .subject("user-4")
                        .claim("roles", List.of("team_lead"))
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(60))
                        .build();

        assertThat(JwtRoleExtractor.hasAnyRole(jwt, Set.of("TEAM_LEAD", "TENANT_ADMIN"))).isTrue();
        assertThat(JwtRoleExtractor.hasAnyRole(jwt, Set.of("DISPUTE_ANALYST"))).isFalse();
        assertThat(JwtRoleExtractor.hasAnyRole(jwt, Set.of())).isFalse();
        assertThat(JwtRoleExtractor.hasAnyRole(jwt, null)).isFalse();
    }

    @Test
    void gatewaySessionNormalizesNullRolesAndCopiesList() {
        GatewaySession withNull = new GatewaySession("sub", "tenant", true, null);
        assertThat(withNull.roles()).isEmpty();

        List<String> source = Arrays.asList("TEAM_LEAD", "DISPUTE_ANALYST");
        GatewaySession session = new GatewaySession("sub", "tenant", true, source);
        assertThat(session.roles()).containsExactly("TEAM_LEAD", "DISPUTE_ANALYST");
        assertThatThrownBy(() -> session.roles().add("EXTRA"))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
