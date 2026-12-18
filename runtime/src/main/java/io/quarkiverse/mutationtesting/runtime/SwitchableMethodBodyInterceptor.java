package io.quarkiverse.mutationtesting.runtime;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Stream;

import jakarta.annotation.Priority;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InvocationContext;

import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;

/**
 * Replaces the body of an intercepted CDI bean business method with a fixed return value when its
 * {@code method-body(...)} mutant is active, without proceeding to the method implementation.
 */
@SwitchableMethodBody
@Interceptor
@Priority(Interceptor.Priority.PLATFORM_BEFORE)
public class SwitchableMethodBodyInterceptor {

    @AroundInvoke
    public Object intercept(InvocationContext context) throws Exception {
        Method method = context.getMethod();
        String className = method.getDeclaringClass().getName();
        List<String> parameterTypes = ActiveMutant.parameterTypesOf(method);
        MutantCoverage.reached(className, method.getName(), parameterTypes);

        String label = replacementLabel(method.getReturnType());
        String active = ActiveMutant.annotationRemovedFrom(className, method.getName(), parameterTypes,
                ActiveMutant.ON_METHOD_BODY);
        if (label.equals(active)) {
            return replacementValue(method.getReturnType());
        }
        return context.proceed();
    }

    static String replacementLabel(Class<?> returnType) {
        if (returnType == void.class || returnType == Void.class) {
            return "method-body(void)";
        }
        if (returnType == boolean.class || returnType == Boolean.class) {
            return "method-body(false)";
        }
        if (returnType == byte.class || returnType == Byte.class
                || returnType == short.class || returnType == Short.class
                || returnType == int.class || returnType == Integer.class
                || returnType == long.class || returnType == Long.class
                || returnType == float.class || returnType == Float.class
                || returnType == double.class || returnType == Double.class
                || returnType == char.class || returnType == Character.class) {
            return "method-body(0)";
        }
        if (returnType == Optional.class || returnType == OptionalInt.class
                || returnType == OptionalLong.class || returnType == OptionalDouble.class
                || returnType == List.class || returnType == Set.class
                || returnType == Map.class || returnType == Collection.class
                || returnType == Iterable.class || returnType == Stream.class
                || returnType == Multi.class) {
            return "method-body(empty)";
        }
        return "method-body(null)";
    }

    static Object replacementValue(Class<?> returnType) {
        if (returnType == void.class || returnType == Void.class) {
            return null;
        }
        if (returnType == boolean.class || returnType == Boolean.class) {
            return Boolean.FALSE;
        }
        if (returnType == byte.class || returnType == Byte.class) {
            return (byte) 0;
        }
        if (returnType == short.class || returnType == Short.class) {
            return (short) 0;
        }
        if (returnType == int.class || returnType == Integer.class) {
            return 0;
        }
        if (returnType == long.class || returnType == Long.class) {
            return 0L;
        }
        if (returnType == float.class || returnType == Float.class) {
            return 0.0f;
        }
        if (returnType == double.class || returnType == Double.class) {
            return 0.0d;
        }
        if (returnType == char.class || returnType == Character.class) {
            return '\0';
        }
        if (returnType == Optional.class) {
            return Optional.empty();
        }
        if (returnType == OptionalInt.class) {
            return OptionalInt.empty();
        }
        if (returnType == OptionalLong.class) {
            return OptionalLong.empty();
        }
        if (returnType == OptionalDouble.class) {
            return OptionalDouble.empty();
        }
        if (returnType == List.class || returnType == Collection.class || returnType == Iterable.class) {
            return List.of();
        }
        if (returnType == Set.class) {
            return Set.of();
        }
        if (returnType == Map.class) {
            return Map.of();
        }
        if (returnType == Stream.class) {
            return Stream.empty();
        }
        if (returnType == Multi.class) {
            return Multi.createFrom().empty();
        }
        if (returnType == Uni.class) {
            return Uni.createFrom().nullItem();
        }
        if (returnType == CompletionStage.class || returnType == CompletableFuture.class) {
            return CompletableFuture.completedFuture(null);
        }
        return null;
    }
}
