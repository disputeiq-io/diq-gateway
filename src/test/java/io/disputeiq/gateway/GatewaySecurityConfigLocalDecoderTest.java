package io.disputeiq.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import io.disputeiq.gateway.infrastructure.GatewaySecurityConfig;
import io.disputeiq.gateway.infrastructure.JwtRoleExtractor;
import io.disputeiq.gateway.infrastructure.TemplateConfig;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

class GatewaySecurityConfigLocalDecoderTest {

    @Test
    void localDecoderPopulatesTenantAndRealmAccessRolesForAllDevTokens() {
        GatewaySecurityConfig config = new GatewaySecurityConfig();
        JwtDecoder decoder =
                config.jwtDecoder(
                        "http://localhost:8180/realms/disputeiq/protocol/openid-connect/certs",
                        new TemplateConfig.ServiceProperties("local"));

        Jwt alpha = decoder.decode("dev-token-alpha");
        assertThat(alpha.getSubject()).isEqualTo("analyst.alpha@issuer-alpha.example");
        assertThat(alpha.getClaimAsString("tenant_id"))
                .isEqualTo("11111111-1111-1111-1111-111111111111");
        assertThat(JwtRoleExtractor.extractRoles(alpha))
                .containsExactly("TEAM_LEAD", "DISPUTE_ANALYST");

        Jwt alphaAnalyst = decoder.decode("dev-token-alpha-analyst");
        assertThat(alphaAnalyst.getSubject()).isEqualTo("analyst.junior@issuer-alpha.example");
        assertThat(alphaAnalyst.getClaimAsString("tenant_id"))
                .isEqualTo("11111111-1111-1111-1111-111111111111");
        assertThat(JwtRoleExtractor.extractRoles(alphaAnalyst)).containsExactly("DISPUTE_ANALYST");

        Jwt beta = decoder.decode("dev-token-beta");
        assertThat(beta.getSubject()).isEqualTo("analyst.beta@acquirer-beta.example");
        assertThat(beta.getClaimAsString("tenant_id"))
                .isEqualTo("22222222-2222-2222-2222-222222222222");
        assertThat(JwtRoleExtractor.extractRoles(beta))
                .containsExactly("TEAM_LEAD", "DISPUTE_ANALYST");

        Jwt betaAnalyst = decoder.decode("dev-token-beta-analyst");
        assertThat(betaAnalyst.getSubject()).isEqualTo("analyst.junior@acquirer-beta.example");
        assertThat(betaAnalyst.getClaimAsString("tenant_id"))
                .isEqualTo("22222222-2222-2222-2222-222222222222");
        assertThat(JwtRoleExtractor.extractRoles(betaAnalyst)).containsExactly("DISPUTE_ANALYST");

        Jwt simulator = decoder.decode("dev-token-simulator");
        assertThat(simulator.getSubject()).isEqualTo("network-simulator@issuer-alpha.example");
        assertThat(simulator.getClaimAsString("tenant_id"))
                .isEqualTo("11111111-1111-1111-1111-111111111111");
        assertThat(JwtRoleExtractor.extractRoles(simulator))
                .containsExactly("PLATFORM_OPERATOR", "TEAM_LEAD", "DISPUTE_ANALYST");

        Jwt qaE2e = decoder.decode("dev-token-e2e");
        assertThat(qaE2e.getSubject()).isEqualTo("qa.e2e@sandbox-e2e.example");
        assertThat(qaE2e.getClaimAsString("tenant_id"))
                .isEqualTo("33333333-3333-3333-3333-333333333333");
        assertThat(JwtRoleExtractor.extractRoles(qaE2e))
                .containsExactly("PLATFORM_OPERATOR", "TEAM_LEAD", "DISPUTE_ANALYST");
    }
}
