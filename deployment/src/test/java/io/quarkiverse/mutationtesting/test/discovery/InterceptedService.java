package io.quarkiverse.mutationtesting.test.discovery;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.util.Nonbinding;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InterceptorBinding;
import jakarta.interceptor.InvocationContext;

/**
 * Methods with interceptor bindings of their own, from their class and through another binding.
 */
@ApplicationScoped
public class InterceptedService {

    @Trimmed
    public String direct(String text) {
        return text;
    }

    @Cleaned
    public String transitive(String text) {
        return text;
    }

    @Cleaned
    @Trimmed
    public String directAndTransitive(String text) {
        return text;
    }

    public String notIntercepted(String text) {
        return text;
    }

    @InterceptorBinding
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ ElementType.TYPE, ElementType.METHOD })
    public @interface Trimmed {
    }

    @Trimmed
    @InterceptorBinding
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ ElementType.TYPE, ElementType.METHOD })
    public @interface Cleaned {
    }

    @InterceptorBinding
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ ElementType.TYPE, ElementType.METHOD })
    public @interface Suffixed {

        @Nonbinding
        String value();
    }

    @Trimmed
    @Interceptor
    @Priority(Interceptor.Priority.APPLICATION)
    public static class TrimmedInterceptor {

        @AroundInvoke
        Object trim(InvocationContext context) throws Exception {
            return ((String) context.proceed()).trim();
        }
    }

    @Suffixed("")
    @Interceptor
    @Priority(Interceptor.Priority.APPLICATION)
    public static class SuffixedInterceptor {

        @AroundInvoke
        Object suffix(InvocationContext context) throws Exception {
            return context.proceed() + context.getInterceptorBinding(Suffixed.class).value();
        }
    }

    @Suffixed("!")
    @ApplicationScoped
    public static class OnClass {

        public String inherited(String text) {
            return text;
        }

        @Suffixed("!")
        public String same(String text) {
            return text;
        }

        @Suffixed("?")
        public String different(String text) {
            return text;
        }
    }
}
