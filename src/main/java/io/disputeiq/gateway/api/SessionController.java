package io.disputeiq.gateway.api;

import io.disputeiq.gateway.domain.GatewaySession;
import io.disputeiq.gateway.infrastructure.JwtRoleExtractor;
import io.disputeiq.platform.tenancy.TenantContext;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Returns the verified session identity and tenant scope resolved at the gateway. */
@RestController
@RequestMapping("/api/v1/session")
public class SessionController {

    @GetMapping
    public GatewaySession currentSession(@AuthenticationPrincipal Jwt jwt) {
        String subject = jwt != null ? jwt.getSubject() : "unknown";
        return new GatewaySession(
                subject,
                TenantContext.require().toString(),
                Thread.currentThread().isVirtual(),
                JwtRoleExtractor.extractRoles(jwt));
    }
}
