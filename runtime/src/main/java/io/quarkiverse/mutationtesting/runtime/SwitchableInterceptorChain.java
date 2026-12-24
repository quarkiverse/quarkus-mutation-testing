package io.quarkiverse.mutationtesting.runtime;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import jakarta.interceptor.InterceptorBinding;

import io.quarkus.arc.InjectableInterceptor;
import io.quarkus.arc.impl.InterceptedMethodMetadata;
import io.quarkus.arc.impl.InterceptorInvocation;

/**
 * Filters ArC's {@link InterceptedMethodMetadata} chain at run time when a mutant that removes a generic CDI
 * interceptor binding is active, and records test coverage for intercepted methods and classes.
 */
public final class SwitchableInterceptorChain {

    static final Set<String> DEDICATED_BINDINGS = Set.of(
            "jakarta.transaction.Transactional",
            SwitchableTransactional.class.getName(),
            SwitchableMethodBody.class.getName(),
            "jakarta.annotation.security.RolesAllowed",
            "jakarta.annotation.security.DenyAll",
            "jakarta.annotation.security.PermitAll",
            "io.quarkus.security.Authenticated",
            "io.quarkus.security.PermissionsAllowed",
            "io.quarkus.security.PermissionsAllowed$List",
            "io.quarkus.hibernate.validator.runtime.interceptor.MethodValidated");

    private static final Field INTERCEPTOR_FIELD = interceptorField();

    private SwitchableInterceptorChain() {
    }

    private static Field interceptorField() {
        try {
            Field field = InterceptorInvocation.class.getDeclaredField("interceptor");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not access InterceptorInvocation.interceptor", e);
        }
    }

    /**
     * Returns {@code metadata} with interceptors bound to the currently mutated interceptor binding removed, or
     * {@code metadata} unchanged when no matching mutant is active.
     */
    public static InterceptedMethodMetadata filter(InterceptedMethodMetadata metadata) {
        if (metadata == null || metadata.method == null || metadata.chain.isEmpty()) {
            return metadata;
        }
        String active = ActiveMutant.current();
        boolean recording = System.getProperty(MutantCoverage.FILE_PROPERTY,
                System.getenv(MutantCoverage.FILE_ENVIRONMENT_VARIABLE)) != null;
        if (active == null && !recording) {
            return metadata;
        }

        if (!hasGenericBinding(metadata.bindings)) {
            return metadata;
        }

        Method method = metadata.method;
        String className = method.getDeclaringClass().getName();
        List<String> parameterTypes = ActiveMutant.parameterTypesOf(method);

        if (recording) {
            MutantCoverage.reached(className, method.getName(), parameterTypes);
            if (inheritsGenericBinding(method, metadata.bindings)) {
                MutantCoverage.reachedClass(className);
            }
        }

        if (active == null) {
            return metadata;
        }

        String skipped = skippedBinding(method, className, parameterTypes, metadata.bindings);
        if (skipped == null) {
            return metadata;
        }

        Set<String> lost = lostWithout(skipped, method, metadata.bindings);
        List<InterceptorInvocation> filteredChain = new ArrayList<>(metadata.chain.size());
        boolean removed = false;
        for (InterceptorInvocation invocation : metadata.chain) {
            if (handlesAnyOf(invocation, lost)) {
                removed = true;
            } else {
                filteredChain.add(invocation);
            }
        }
        if (!removed) {
            return metadata;
        }

        Set<Annotation> filteredBindings = new LinkedHashSet<>();
        for (Annotation binding : metadata.bindings) {
            if (!lost.contains(binding.annotationType().getName())) {
                filteredBindings.add(binding);
            }
        }
        return new InterceptedMethodMetadata(filteredChain, method, filteredBindings, metadata.aroundInvokeForward);
    }

    private static boolean hasGenericBinding(Set<Annotation> bindings) {
        for (Annotation binding : bindings) {
            if (!DEDICATED_BINDINGS.contains(binding.annotationType().getName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean inheritsGenericBinding(Method method, Set<Annotation> bindings) {
        Class<?> declaring = method.getDeclaringClass();
        for (Annotation binding : bindings) {
            Class<? extends Annotation> type = binding.annotationType();
            if (!DEDICATED_BINDINGS.contains(type.getName())
                    && method.getDeclaredAnnotation(type) == null
                    && declaring.getDeclaredAnnotation(type) != null) {
                return true;
            }
        }
        return false;
    }

    private static String skippedBinding(Method method, String className, List<String> parameterTypes,
            Set<Annotation> bindings) {
        String methodBinding = ActiveMutant.annotationRemovedFrom(className, method.getName(), parameterTypes,
                ActiveMutant.ON_METHOD);
        if (methodBinding != null && !DEDICATED_BINDINGS.contains(methodBinding)
                && containsBinding(bindings, methodBinding)) {
            return declaresAnnotation(method.getDeclaringClass(), methodBinding) ? null : methodBinding;
        }
        String classBinding = ActiveMutant.annotationRemovedFromClass(className);
        if (classBinding != null && !DEDICATED_BINDINGS.contains(classBinding)
                && containsBinding(bindings, classBinding)
                && !declaresAnnotation(method, classBinding)) {
            return classBinding;
        }
        return null;
    }

    private static boolean containsBinding(Set<Annotation> bindings, String bindingName) {
        for (Annotation binding : bindings) {
            if (binding.annotationType().getName().equals(bindingName)) {
                return true;
            }
        }
        return false;
    }

    private static boolean declaresAnnotation(AnnotatedElement element, String annotationName) {
        for (Annotation annotation : element.getDeclaredAnnotations()) {
            if (annotation.annotationType().getName().equals(annotationName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The bindings that are gone with the skipped one: itself and the ones that it brings to the method, unless
     * another annotation of the method or of its class brings them too.
     */
    private static Set<String> lostWithout(String skipped, Method method, Set<Annotation> bindings) {
        Set<String> lost = new HashSet<>();
        for (Annotation binding : bindings) {
            if (binding.annotationType().getName().equals(skipped)) {
                addWithTransitiveBindings(binding.annotationType(), lost);
            }
        }
        Set<String> kept = new HashSet<>();
        for (AnnotatedElement element : List.of(method, method.getDeclaringClass())) {
            for (Annotation annotation : element.getDeclaredAnnotations()) {
                if (!annotation.annotationType().getName().equals(skipped)) {
                    addWithTransitiveBindings(annotation.annotationType(), kept);
                }
            }
        }
        lost.removeAll(kept);
        return lost;
    }

    private static void addWithTransitiveBindings(Class<? extends Annotation> type, Set<String> bindings) {
        if (!bindings.add(type.getName())) {
            return;
        }
        for (Annotation annotation : type.getDeclaredAnnotations()) {
            if (annotation.annotationType().isAnnotationPresent(InterceptorBinding.class)) {
                addWithTransitiveBindings(annotation.annotationType(), bindings);
            }
        }
    }

    private static boolean handlesAnyOf(InterceptorInvocation invocation, Set<String> lost) {
        try {
            InjectableInterceptor<?> interceptor = (InjectableInterceptor<?>) INTERCEPTOR_FIELD.get(invocation);
            for (Annotation binding : interceptor.getInterceptorBindings()) {
                if (lost.contains(binding.annotationType().getName())) {
                    return true;
                }
            }
            return false;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Could not read InterceptorInvocation.interceptor", e);
        }
    }
}
