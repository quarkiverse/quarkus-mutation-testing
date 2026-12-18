package io.quarkiverse.mutationtesting.runtime;

import java.security.Permission;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.enterprise.context.spi.CreationalContext;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;

import io.quarkus.arc.Arc;
import io.quarkus.arc.ArcContainer;
import io.quarkus.security.StringPermission;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.vertx.http.runtime.PolicyConfig;
import io.quarkus.vertx.http.runtime.PolicyMappingConfig;
import io.quarkus.vertx.http.runtime.PolicyMappingConfig.AppliesTo;
import io.quarkus.vertx.http.runtime.VertxHttpConfig;
import io.quarkus.vertx.http.runtime.security.HttpSecurityPolicy;
import io.quarkus.vertx.http.runtime.security.HttpSecurityPolicy.AuthorizationRequestContext;
import io.quarkus.vertx.http.runtime.security.HttpSecurityPolicy.CheckResult;
import io.quarkus.vertx.http.runtime.security.ImmutablePathMatcher;
import io.quarkus.vertx.http.runtime.security.PathMatchingHttpSecurityPolicy;
import io.smallrye.mutiny.Uni;
import io.vertx.ext.web.RoutingContext;

/**
 * Runtime hook called from {@code AbstractPathMatchingHttpSecurityPolicy#checkPermission} in tests so that
 * HTTP permission entries ({@code quarkus.http.auth.permission.*}) record coverage and can be skipped one at a
 * time while the corresponding configuration mutant is active.
 */
public final class SwitchableHttpPermissionPolicy {

    private static final String PREFIX = "quarkus.http.auth.permission";

    private SwitchableHttpPermissionPolicy() {
    }

    /**
     * Records HTTP permission coverage and, when a matching permission mutant is active, evaluates the
     * remaining permissions instead of letting Quarkus run the muted permission. Returns {@code null} to
     * run Quarkus's original check unchanged.
     */
    public static Uni<CheckResult> checkPermission(Object policy, RoutingContext event, Uni<SecurityIdentity> identity,
            AuthorizationRequestContext requestContext) {
        if (!(policy instanceof PathMatchingHttpSecurityPolicy)) {
            return null;
        }
        ArcContainer container = Arc.container();
        if (container == null) {
            return null;
        }
        VertxHttpConfig httpConfig = container.instance(VertxHttpConfig.class).get();
        if (httpConfig == null) {
            return null;
        }
        String path = event.normalizedPath();
        String method = event.request().method().name();
        List<PermissionEntry> active = matchingEntries(httpConfig, path, method, null);
        for (PermissionEntry entry : active) {
            if (!"permit".equalsIgnoreCase(entry.mapping().policy().trim())) {
                MutantCoverage.reachedConfig(PREFIX + "." + entry.name());
            }
        }
        String muted = ActiveMutant.configMutant(PREFIX);
        if (muted == null || active.stream().noneMatch(entry -> entry.name().equals(muted))) {
            return null;
        }
        List<PermissionEntry> remaining = matchingEntries(httpConfig, path, method, muted);
        if (remaining.isEmpty()) {
            return CheckResult.permit();
        }
        return checkSequentially(httpConfig, remaining, 0, event, identity, requestContext);
    }

    private static List<PermissionEntry> matchingEntries(VertxHttpConfig httpConfig, String path, String method,
            String excluded) {
        Map<String, PolicyMappingConfig> permissions = httpConfig.auth().permissions();
        if (permissions == null || permissions.isEmpty()) {
            return List.of();
        }
        ImmutablePathMatcher.ImmutablePathMatcherBuilder<List<PermissionEntry>> unsharedBuilder = ImmutablePathMatcher
                .<List<PermissionEntry>> builder()
                .handlerAccumulator(List::addAll);
        boolean hasUnshared = false;
        List<ImmutablePathMatcher<List<PermissionEntry>>> sharedMatchers = new ArrayList<>();

        for (Map.Entry<String, PolicyMappingConfig> entry : permissions.entrySet()) {
            String name = entry.getKey();
            PolicyMappingConfig mapping = entry.getValue();
            if (name.equals(excluded) || !mapping.enabled().orElse(true) || mapping.appliesTo() != AppliesTo.ALL) {
                continue;
            }
            List<String> paths = mapping.paths().orElse(List.of());
            if (paths.isEmpty()) {
                continue;
            }
            Set<String> methods = new HashSet<>();
            for (String m : mapping.methods().orElse(List.of())) {
                methods.add(m.toUpperCase());
            }
            PermissionEntry permissionEntry = new PermissionEntry(name, mapping, methods);
            if (mapping.shared()) {
                ImmutablePathMatcher.ImmutablePathMatcherBuilder<List<PermissionEntry>> sharedBuilder = ImmutablePathMatcher
                        .<List<PermissionEntry>> builder()
                        .handlerAccumulator(List::addAll);
                for (String pattern : paths) {
                    sharedBuilder.addPath(pattern, new ArrayList<>(List.of(permissionEntry)));
                }
                sharedMatchers.add(sharedBuilder.build());
            } else {
                for (String pattern : paths) {
                    unsharedBuilder.addPath(pattern, new ArrayList<>(List.of(permissionEntry)));
                    hasUnshared = true;
                }
            }
        }

        List<PermissionEntry> matched = new ArrayList<>();
        for (ImmutablePathMatcher<List<PermissionEntry>> shared : sharedMatchers) {
            collectMethodMatches(shared.match(path), method, matched);
        }
        if (hasUnshared) {
            collectMethodMatches(unsharedBuilder.build().match(path), method, matched);
        }
        return matched;
    }

    private static void collectMethodMatches(ImmutablePathMatcher.PathMatch<List<PermissionEntry>> pathMatch,
            String method, List<PermissionEntry> matched) {
        if (pathMatch == null || pathMatch.getValue() == null) {
            return;
        }
        String upperMethod = method.toUpperCase();
        List<PermissionEntry> specific = new ArrayList<>();
        List<PermissionEntry> allMethods = new ArrayList<>();
        for (PermissionEntry candidate : pathMatch.getValue()) {
            if (candidate.methods().isEmpty()) {
                allMethods.add(candidate);
            } else if (candidate.methods().contains(upperMethod)) {
                specific.add(candidate);
            }
        }
        matched.addAll(specific.isEmpty() ? allMethods : specific);
    }

    private static Uni<CheckResult> checkSequentially(VertxHttpConfig httpConfig, List<PermissionEntry> entries,
            int index, RoutingContext event, Uni<SecurityIdentity> identity, AuthorizationRequestContext requestContext) {
        if (index >= entries.size()) {
            return CheckResult.permit();
        }
        return evaluatePolicy(httpConfig, entries.get(index).mapping().policy(), event, identity, requestContext)
                .flatMap(result -> result.isPermitted()
                        ? checkSequentially(httpConfig, entries, index + 1, event, identity, requestContext)
                        : CheckResult.deny());
    }

    private static Uni<CheckResult> evaluatePolicy(VertxHttpConfig httpConfig, String policyName, RoutingContext event,
            Uni<SecurityIdentity> identity, AuthorizationRequestContext requestContext) {
        if ("permit".equalsIgnoreCase(policyName)) {
            return CheckResult.permit();
        }
        if ("deny".equalsIgnoreCase(policyName)) {
            return CheckResult.deny();
        }
        if ("authenticated".equalsIgnoreCase(policyName)) {
            return identity.map(id -> id == null || id.isAnonymous() ? CheckResult.DENY : CheckResult.PERMIT);
        }
        PolicyConfig rolePolicy = httpConfig.auth().rolePolicy().get(policyName);
        if (rolePolicy != null) {
            return evaluateRolePolicy(rolePolicy, identity);
        }
        HttpSecurityPolicy customPolicy = findNamedPolicy(policyName);
        if (customPolicy != null) {
            return customPolicy.checkPermission(event, identity, requestContext);
        }
        return CheckResult.deny();
    }

    private static Uni<CheckResult> evaluateRolePolicy(PolicyConfig rolePolicy, Uni<SecurityIdentity> identity) {
        return identity.flatMap(id -> {
            if (id == null || id.isAnonymous()) {
                return CheckResult.deny();
            }
            List<String> rolesAllowed = rolePolicy.rolesAllowed();
            boolean roleMatches = rolesAllowed.isEmpty();
            for (String role : rolesAllowed) {
                if ("**".equals(role) || id.hasRole(role)) {
                    roleMatches = true;
                    break;
                }
            }
            if (!roleMatches) {
                return CheckResult.deny();
            }
            if (rolePolicy.permissions().isEmpty() && rolePolicy.roles().isEmpty()) {
                return CheckResult.permit();
            }
            List<Permission> requiredPermissions = new ArrayList<>();
            for (Map.Entry<String, List<String>> permEntry : rolePolicy.permissions().entrySet()) {
                requiredPermissions.add(new StringPermission(permEntry.getKey(),
                        permEntry.getValue().toArray(String[]::new)));
            }
            for (Map.Entry<String, List<String>> rolePerm : rolePolicy.roles().entrySet()) {
                if (id.hasRole(rolePerm.getKey())) {
                    for (String perm : rolePerm.getValue()) {
                        requiredPermissions.add(new StringPermission(perm));
                    }
                }
            }
            return checkRequiredPermissions(id, requiredPermissions, 0);
        });
    }

    private static Uni<CheckResult> checkRequiredPermissions(SecurityIdentity id, List<Permission> permissions, int index) {
        if (index >= permissions.size()) {
            return CheckResult.permit();
        }
        return id.checkPermission(permissions.get(index))
                .flatMap(granted -> granted ? checkRequiredPermissions(id, permissions, index + 1) : CheckResult.deny());
    }

    private static HttpSecurityPolicy findNamedPolicy(String policyName) {
        BeanManager beanManager = Arc.container().beanManager();
        for (Bean<?> bean : beanManager.getBeans(HttpSecurityPolicy.class)) {
            CreationalContext<?> context = beanManager.createCreationalContext(bean);
            HttpSecurityPolicy policy = (HttpSecurityPolicy) beanManager.getReference(bean,
                    HttpSecurityPolicy.class, context);
            if (policyName.equals(policy.name())) {
                return policy;
            }
        }
        return null;
    }

    private record PermissionEntry(String name, PolicyMappingConfig mapping, Set<String> methods) {
    }
}
