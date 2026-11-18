package io.disputeiq.gateway.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.disputeiq.platform.ratelimit.TenantRateLimiter;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.filter.OncePerRequestFilter;

/** Enforces per-tenant request quotas inside the authenticated tenant scope. */
public class TenantRateLimitFilter extends OncePerRequestFilter {

    private final TenantRateLimiter rateLimiter;
    private final int maxRequestsPerMinute;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public TenantRateLimitFilter(
            TenantRateLimiter rateLimiter,
            int maxRequestsPerMinute,
            Clock clock,
            ObjectMapper objectMapper) {
        this.rateLimiter = rateLimiter;
        this.maxRequestsPerMinute = maxRequestsPerMinute;
        this.clock = clock;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        Optional<TenantId> tenant = TenantContext.current();
        if (tenant.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean allowed =
                rateLimiter.tryAcquire(
                        tenant.get(), maxRequestsPerMinute, Duration.ofMinutes(1), clock.instant());
        if (!allowed) {
            ProblemDetail problem =
                    ProblemDetail.forStatusAndDetail(
                            HttpStatus.TOO_MANY_REQUESTS,
                            "Per-tenant rate limit exceeded for tenant " + tenant.get());
            problem.setType(URI.create("https://disputeiq.io/errors/rate-limit-exceeded"));
            problem.setTitle("Rate Limit Exceeded");
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader(HttpHeaders.RETRY_AFTER, "60");
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            objectMapper.writeValue(response.getOutputStream(), problem);
            return;
        }

        filterChain.doFilter(request, response);
    }
}
