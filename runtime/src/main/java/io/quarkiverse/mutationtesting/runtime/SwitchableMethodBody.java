package io.quarkiverse.mutationtesting.runtime;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.interceptor.InterceptorBinding;

/**
 * Added to application CDI beans when method body mutation is enabled so {@link SwitchableMethodBodyInterceptor}
 * can replace a method's body with a fixed return value when the matching mutant is active.
 */
@InterceptorBinding
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.TYPE, ElementType.METHOD })
public @interface SwitchableMethodBody {
}
