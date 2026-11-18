package io.disputeiq.gateway.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Resolves {@link TenantId} exclusively from the verified JWT {@code tenant_id} claim and binds it
 * to {@link TenantContext} for the duration of the request.
 */
public class JwtTenantContextFilter extends OncePerRequestFilter {

    private static final String TENANT_CLAIM = "tenant_id";

    private final ObjectMapper objectMapper;

    public JwtTenantContextFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuth)) {
            filterChain.doFilter(request, response);
            return;
        }

        String rawTenantId = jwtAuth.getToken().getClaimAsString(TENANT_CLAIM);
        if (rawTenantId == null || rawTenantId.isBlank()) {
            writeForbidden(response, "Authenticated JWT is missing required 'tenant_id' claim");
            return;
        }

        TenantId tenantId;
        try {
            tenantId = TenantId.of(rawTenantId);
        } catch (IllegalArgumentException ex) {
            writeForbidden(response, "Authenticated JWT 'tenant_id' claim is not a valid UUID");
            return;
        }

        try {
            TenantContext.callWith(
                    tenantId,
                    () -> {
                        filterChain.doFilter(request, response);
                        return null;
                    });
        } catch (ServletException | IOException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ServletException("Unexpected failure inside JWT tenant scope", ex);
        }
    }

    private void writeForbidden(HttpServletResponse response, String detail) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, detail);
        problem.setType(URI.create("https://disputeiq.io/errors/missing-tenant-claim"));
        problem.setTitle("Missing Tenant Claim");
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), problem);
    }
}
