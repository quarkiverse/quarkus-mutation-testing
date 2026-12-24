package io.quarkiverse.mutationtesting.runtime;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.enterprise.inject.Default;
import jakarta.enterprise.inject.Instance;

import io.quarkus.arc.Arc;
import io.quarkus.arc.ArcContainer;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.vertx.http.runtime.PolicyMappingConfig;
import io.quarkus.vertx.http.runtime.PolicyMappingConfig.AppliesTo;
import io.quarkus.vertx.http.runtime.VertxHttpBuildTimeConfig;
import io.quarkus.vertx.http.runtime.VertxHttpConfig;
import io.quarkus.vertx.http.runtime.security.AbstractPathMatchingHttpSecurityPolicy;
import io.quarkus.vertx.http.runtime.security.HttpSecurityConfiguration;
import io.quarkus.vertx.http.runtime.security.HttpSecurityPolicy;
import io.quarkus.vertx.http.runtime.security.PathMatchingHttpSecurityPolicy;
import io.smallrye.mutiny.Uni;
import io.vertx.ext.web.RoutingContext;

/**
 * Runtime hook called from {@link AbstractPathMatchingHttpSecurityPolicy} in tests so that HTTP permission
 * entries ({@code quarkus.http.auth.permission.*}) record coverage and can be removed one at a time while the
 * corresponding configuration mutant is active.
 * <p>
 * The rules of Quarkus are not repeated here. Without a permission, the request is checked by another policy
 * of Quarkus, built from the permissions that are left. A permission is reached by a request when Quarkus
 * would choose other checks for that request without it.
 */
public final class SwitchableHttpPermissionPolicy {

    private static final String PREFIX = "quarkus.http.auth.permission";

    private static final Map<Object, SwitchableHttpPermissionPolicy> SWITCHABLE = Collections
            .synchronizedMap(new WeakHashMap<>());

    private final AppliesTo appliesTo;
    private final VertxHttpConfig httpConfig;
    private final String rootPath;
    private final Instance<HttpSecurityPolicy> installedPolicies;
    private final Map<String, Object> configured = new LinkedHashMap<>();
    private final List<Object> programmatic;
    private final Map<String, Object> policiesWithout = new ConcurrentHashMap<>();
    private final Object choice;
    private final Map<String, Object> choicesWithout = new LinkedHashMap<>();

    private SwitchableHttpPermissionPolicy(AppliesTo appliesTo, ArcContainer container) {
        this.appliesTo = appliesTo;
        this.httpConfig = container.instance(VertxHttpConfig.class).get();
        this.rootPath = container.instance(VertxHttpBuildTimeConfig.class).get().rootPath();
        this.installedPolicies = container.select(HttpSecurityPolicy.class, Default.Literal.INSTANCE);
        Map<String, PolicyMappingConfig> permissions = httpConfig.auth().permissions();
        permissions.forEach((name, permission) -> {
            List<?> effective = (List<?>) QuarkusInternals.call(QuarkusInternals.TO_PERMISSIONS, null,
                    Map.of(name, permission));
            if (!effective.isEmpty()) {
                configured.put(name, effective.get(0));
            }
        });
        List<?> all = (List<?>) QuarkusInternals.call(QuarkusInternals.ALL_PERMISSIONS,
                QuarkusInternals.call(QuarkusInternals.CONFIGURATION, null));
        this.programmatic = List.copyOf(all.subList(configured.size(), all.size()));

        Map<String, Object> marked = new LinkedHashMap<>();
        configured.forEach((name, permission) -> marked.put(name, QuarkusInternals.withMarkerPolicy(permission)));
        List<Object> markedProgrammatic = programmatic.stream().map(QuarkusInternals::withMarkerPolicy).toList();
        this.choice = policyOf(marked.values(), markedProgrammatic);
        for (String name : marked.keySet()) {
            if (!"permit".equalsIgnoreCase(permissions.get(name).policy().trim())) {
                choicesWithout.put(name, policyOf(without(marked, name), markedProgrammatic));
            }
        }
    }

    /**
     * The policy that has to check the request: the given one, or the one without the permission that the
     * active mutant removes.
     *
     * @param policy the {@code AbstractPathMatchingHttpSecurityPolicy} that Quarkus is about to use
     */
    public static Object inForce(Object policy, RoutingContext event) {
        String removed = ActiveMutant.configMutant(PREFIX);
        if (removed == null && !MutantCoverage.isRecording()) {
            return policy;
        }
        AppliesTo appliesTo = appliesTo(policy);
        ArcContainer container = Arc.container();
        if (appliesTo == null || container == null) {
            return policy;
        }
        SwitchableHttpPermissionPolicy switchable = SWITCHABLE.computeIfAbsent(policy,
                original -> new SwitchableHttpPermissionPolicy(appliesTo, container));
        switchable.recordReached(event);
        return removed == null || !switchable.configured.containsKey(removed) ? policy
                : switchable.policyWithout(removed);
    }

    /**
     * Quarkus checks the permissions of the endpoints with a plain path matching policy. The management
     * interface has permissions of its own, which are not mutated.
     */
    private static AppliesTo appliesTo(Object policy) {
        if (policy instanceof PathMatchingHttpSecurityPolicy) {
            return AppliesTo.ALL;
        }
        return policy.getClass() == AbstractPathMatchingHttpSecurityPolicy.class ? AppliesTo.JAXRS : null;
    }

    private void recordReached(RoutingContext event) {
        if (!MutantCoverage.isRecording()) {
            return;
        }
        Object chosen = QuarkusInternals.call(QuarkusInternals.CHOOSE_CHECKS, choice, event);
        choicesWithout.forEach((name, choiceWithout) -> {
            if (!chosen.equals(QuarkusInternals.call(QuarkusInternals.CHOOSE_CHECKS, choiceWithout, event))) {
                MutantCoverage.reachedConfig(PREFIX + "." + name);
            }
        });
    }

    private Object policyWithout(String removed) {
        return policiesWithout.computeIfAbsent(removed, name -> policyOf(without(configured, name), programmatic));
    }

    private Object policyOf(Collection<Object> configuredPermissions, List<Object> programmaticPermissions) {
        List<Object> permissions = new ArrayList<>(configuredPermissions);
        permissions.addAll(programmaticPermissions);
        return QuarkusInternals.create(QuarkusInternals.POLICY, permissions, httpConfig.auth().rolePolicy(), rootPath,
                installedPolicies, appliesTo);
    }

    private static Collection<Object> without(Map<String, Object> permissions, String removed) {
        Map<String, Object> remaining = new LinkedHashMap<>(permissions);
        remaining.remove(removed);
        return remaining.values();
    }

    /**
     * Stands for the policy of one permission, to recognize the permission among the chosen checks.
     */
    private static final class MarkerPolicy implements HttpSecurityPolicy {

        @Override
        public Uni<CheckResult> checkPermission(RoutingContext request, Uni<SecurityIdentity> identity,
                AuthorizationRequestContext requestContext) {
            throw new UnsupportedOperationException("Only used to find the permissions of a request");
        }
    }

    /**
     * The members of Quarkus that build a path matching policy. They are not public, and looked up only when
     * mutants are run, so that other tests do not depend on them.
     */
    private static final class QuarkusInternals {

        static final Constructor<?> POLICY;
        static final Method CHOOSE_CHECKS;
        static final Method CONFIGURATION;
        static final Method ALL_PERMISSIONS;
        static final Method TO_PERMISSIONS;
        private static final Class<?> PERMISSION;
        private static final Constructor<?> NAMED_POLICY;

        static {
            try {
                String configuration = HttpSecurityConfiguration.class.getName();
                ClassLoader loader = HttpSecurityConfiguration.class.getClassLoader();
                PERMISSION = Class.forName(configuration + "$HttpPermissionCarrier", false, loader);
                NAMED_POLICY = accessible(Class.forName(configuration + "$Policy", false, loader)
                        .getDeclaredConstructor(String.class, HttpSecurityPolicy.class));
                POLICY = accessible(AbstractPathMatchingHttpSecurityPolicy.class.getDeclaredConstructor(List.class,
                        Map.class, String.class, Instance.class, AppliesTo.class));
                CHOOSE_CHECKS = accessible(AbstractPathMatchingHttpSecurityPolicy.class
                        .getDeclaredMethod("getHttpSecurityPolicies", RoutingContext.class));
                CONFIGURATION = accessible(HttpSecurityConfiguration.class.getDeclaredMethod("get"));
                ALL_PERMISSIONS = accessible(HttpSecurityConfiguration.class.getDeclaredMethod("httpPermissions"));
                TO_PERMISSIONS = accessible(HttpSecurityConfiguration.class
                        .getDeclaredMethod("adaptToHttpPermissionCarriers", Map.class));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(
                        "The mutants of " + PREFIX + ".* cannot be run with this version of Quarkus", e);
            }
        }

        static Object withMarkerPolicy(Object permission) {
            Object marker = create(NAMED_POLICY, null, new MarkerPolicy());
            return Proxy.newProxyInstance(PERMISSION.getClassLoader(), new Class<?>[] { PERMISSION },
                    (proxy, method, arguments) -> method.getName().equals("getPolicy") ? marker
                            : call(accessible(method), permission, arguments));
        }

        static Object call(Method method, Object target, Object... arguments) {
            try {
                return method.invoke(target, arguments);
            } catch (InvocationTargetException e) {
                throw unwrapped(e);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }

        static Object create(Constructor<?> constructor, Object... arguments) {
            try {
                return constructor.newInstance(arguments);
            } catch (InvocationTargetException e) {
                throw unwrapped(e);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }

        private static RuntimeException unwrapped(InvocationTargetException e) {
            return e.getCause() instanceof RuntimeException cause ? cause : new IllegalStateException(e.getCause());
        }

        private static <T extends AccessibleObject> T accessible(T member) {
            member.setAccessible(true);
            return member;
        }
    }
}
