package io.quarkiverse.mutationtesting.runtime;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;

import io.quarkus.arc.Arc;
import io.quarkus.security.spi.runtime.MethodDescription;
import io.quarkus.security.spi.runtime.SecurityCheck;
import io.quarkus.security.spi.runtime.SecurityCheckStorage;
import io.smallrye.common.annotation.Identifier;

/**
 * Replaces the security check storage of Quarkus in tests and hands out checks that can be switched off,
 * so that the mutant that removes a security annotation can be tried without building and starting
 * the application again.
 * <p>
 * The storage of Quarkus is looked up on first use and not injected, because this bean has the same
 * type and takes its place.
 */
@Alternative
@Priority(1)
@ApplicationScoped
public class SwitchableSecurityCheckStorage implements SecurityCheckStorage {

    private static final Set<String> METHOD_OR_CLASS_SECURITY_ANNOTATIONS = Set.of(
            "jakarta.annotation.security.RolesAllowed",
            "jakarta.annotation.security.DenyAll",
            "jakarta.annotation.security.PermitAll",
            "io.quarkus.security.Authenticated",
            "io.quarkus.security.PermissionsAllowed",
            "io.quarkus.security.PermissionsAllowed$List");

    private final Map<MethodDescription, SecurityCheck> switchableChecks = new ConcurrentHashMap<>();
    private volatile SecurityCheckStorage original;

    @Inject
    @Any
    Instance<SecurityCheck> checksOfClasses;

    @Override
    public SecurityCheck getSecurityCheck(MethodDescription methodDescription) {
        SecurityCheckStorage storage = original();
        SecurityCheck check = storage.getSecurityCheck(methodDescription);
        if (check == null) {
            return null;
        }
        return switchableChecks.computeIfAbsent(methodDescription,
                method -> new SwitchableSecurityCheck(check, checkWithoutTheAnnotationOf(method, storage),
                        storage.getDefaultSecurityCheck(), inheritsClassSecurity(method), method));
    }

    private static boolean inheritsClassSecurity(MethodDescription description) {
        try {
            ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            Class<?> declaring = Class.forName(description.getClassName(), false,
                    classLoader != null ? classLoader : SwitchableSecurityCheckStorage.class.getClassLoader());
            if (!hasAnySecurityAnnotation(declaring.getDeclaredAnnotations())) {
                return false;
            }
            Method method = findMethod(declaring, description.getMethodName(), description.getParameterTypes());
            return method != null && !hasAnySecurityAnnotation(method.getDeclaredAnnotations());
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    private static Method findMethod(Class<?> type, String name, String[] parameterTypes) {
        Class<?> current = type;
        while (current != null) {
            for (Method candidate : current.getDeclaredMethods()) {
                if (candidate.getName().equals(name)
                        && matchesParameters(candidate.getParameterTypes(), parameterTypes)) {
                    return candidate;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private static boolean matchesParameters(Class<?>[] actual, String[] expected) {
        if (expected == null) {
            return actual.length == 0;
        }
        if (actual.length != expected.length) {
            return false;
        }
        for (int i = 0; i < actual.length; i++) {
            if (!actual[i].getName().equals(expected[i])) {
                return false;
            }
        }
        return Arrays.equals(Arrays.stream(actual).map(Class::getName).toArray(String[]::new), expected);
    }

    private static boolean hasAnySecurityAnnotation(Annotation[] annotations) {
        for (Annotation annotation : annotations) {
            if (METHOD_OR_CLASS_SECURITY_ANNOTATIONS.contains(annotation.annotationType().getName())) {
                return true;
            }
        }
        return false;
    }

    private SecurityCheck checkWithoutTheAnnotationOf(MethodDescription method, SecurityCheckStorage storage) {
        Instance<SecurityCheck> ofTheClass = checksOfClasses.select(Identifier.Literal.of(method.getClassName()));
        return ofTheClass.isResolvable() ? ofTheClass.get() : storage.getDefaultSecurityCheck();
    }

    @Override
    public SecurityCheck getDefaultSecurityCheck() {
        return original().getDefaultSecurityCheck();
    }

    private SecurityCheckStorage original() {
        SecurityCheckStorage storage = original;
        if (storage == null) {
            BeanManager beanManager = Arc.container().beanManager();
            for (Bean<?> bean : beanManager.getBeans(SecurityCheckStorage.class)) {
                if (!SwitchableSecurityCheckStorage.class.equals(bean.getBeanClass())) {
                    storage = (SecurityCheckStorage) beanManager.getReference(bean, SecurityCheckStorage.class,
                            beanManager.createCreationalContext(bean));
                }
            }
            if (storage == null) {
                throw new IllegalStateException("The security check storage of Quarkus was not found");
            }
            original = storage;
        }
        return storage;
    }
}
