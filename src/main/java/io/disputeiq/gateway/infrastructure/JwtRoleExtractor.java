package io.disputeiq.gateway.infrastructure;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.oauth2.jwt.Jwt;

/** Extracts normalized role claims from Keycloak OIDC and flat-role JWTs. */
public final class JwtRoleExtractor {

    private JwtRoleExtractor() {}

    public static List<String> extractRoles(Jwt jwt) {
        if (jwt == null) {
            return List.of();
        }
        Set<String> orderedRoles = new LinkedHashSet<>();
        Object realmAccess = jwt.getClaims().get("realm_access");
        if (realmAccess instanceof Map<?, ?> realmAccessMap) {
            appendRoles(realmAccessMap.get("roles"), orderedRoles);
        }
        appendRoles(jwt.getClaims().get("roles"), orderedRoles);
        return List.copyOf(orderedRoles);
    }

    public static boolean hasAnyRole(Jwt jwt, Set<String> allowedRoles) {
        if (jwt == null || allowedRoles == null || allowedRoles.isEmpty()) {
            return false;
        }
        Set<String> normalizedAllowed =
                allowedRoles.stream()
                        .filter(Objects::nonNull)
                        .map(role -> role.trim().toUpperCase(Locale.ROOT))
                        .collect(Collectors.toSet());
        return extractRoles(jwt).stream()
                .anyMatch(role -> normalizedAllowed.contains(role.toUpperCase(Locale.ROOT)));
    }

    private static void appendRoles(Object claimValue, Set<String> target) {
        if (!(claimValue instanceof Collection<?> items)) {
            return;
        }
        for (Object item : items) {
            if (item instanceof String role) {
                String trimmed = role.trim();
                if (!trimmed.isEmpty()) {
                    target.add(trimmed);
                }
            }
        }
    }
}
