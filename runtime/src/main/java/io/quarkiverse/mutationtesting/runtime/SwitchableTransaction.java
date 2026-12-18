package io.quarkiverse.mutationtesting.runtime;

import java.lang.reflect.Method;

import jakarta.interceptor.InvocationContext;
import jakarta.transaction.Transactional;

/**
 * What the two interceptors around the transactional interceptor share for one method call.
 */
final class SwitchableTransaction {

    static final String TRANSACTIONAL = "jakarta.transaction.Transactional";
    static final String CALLER_TRANSACTION = SwitchableTransaction.class.getName() + ".callerTransaction";
    static final String FAILURE = SwitchableTransaction.class.getName() + ".failure";
    static final String RESULT = SwitchableTransaction.class.getName() + ".result";

    private SwitchableTransaction() {
    }

    static boolean hasOwnAnnotation(InvocationContext context) {
        return context.getMethod().getAnnotation(Transactional.class) != null;
    }

    /**
     * The kind of transaction that the called method or its class asks for, or {@code null} when neither
     * has {@code @Transactional}.
     */
    static Transactional.TxType typeOf(InvocationContext context) {
        Transactional transactional = context.getMethod().getAnnotation(Transactional.class);
        if (transactional == null) {
            transactional = ofTheClass(context);
        }
        return transactional == null ? null : transactional.value();
    }

    /**
     * The {@code @Transactional} of the class of the called bean, or {@code null} when the class has none.
     */
    static Transactional ofTheClass(InvocationContext context) {
        Object target = context.getTarget();
        Class<?> beanClass = target == null ? context.getMethod().getDeclaringClass() : target.getClass();
        return beanClass.getAnnotation(Transactional.class);
    }

    static Class<?> classDeclaringTransactional(InvocationContext context) {
        Object target = context.getTarget();
        Class<?> current = target == null ? context.getMethod().getDeclaringClass() : target.getClass();
        while (current != null && current != Object.class) {
            if (current.getDeclaredAnnotation(Transactional.class) != null) {
                return current;
            }
            current = current.getSuperclass();
        }
        return null;
    }

    static boolean isRemovedFrom(InvocationContext context) {
        return isRemovedFromMethod(context) || isRemovedFromClass(context);
    }

    static boolean isRemovedFromMethod(InvocationContext context) {
        Method method = context.getMethod();
        return TRANSACTIONAL.equals(ActiveMutant.annotationRemovedFrom(
                method.getDeclaringClass().getName(), method.getName(),
                ActiveMutant.parameterTypesOf(method), ActiveMutant.ON_METHOD));
    }

    static boolean isRemovedFromClass(InvocationContext context) {
        if (hasOwnAnnotation(context)) {
            return false;
        }
        Class<?> declaring = classDeclaringTransactional(context);
        return declaring != null && TRANSACTIONAL.equals(ActiveMutant.annotationRemovedFromClass(declaring.getName()));
    }
}
