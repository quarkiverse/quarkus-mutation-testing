package io.quarkiverse.mutationtesting.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InterceptorBinding;
import jakarta.interceptor.InvocationContext;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.MutantCoverage;
import io.quarkus.test.QuarkusExtensionTest;

public class SwitchableInterceptorBindingTest {

    @RegisterExtension
    static final QuarkusExtensionTest unitTest = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClasses(
                    TrimResult.class,
                    AuditCall.class,
                    AuditLog.class,
                    TrimResultInterceptor.class,
                    AuditCallInterceptor.class,
                    InterceptedBean.class,
                    ClassLevelBean.class));

    @Inject
    InterceptedBean bean;

    @Inject
    ClassLevelBean classLevelBean;

    @Inject
    AuditLog auditLog;

    @AfterEach
    void reset() {
        System.clearProperty(ActiveMutant.PROPERTY);
        System.clearProperty(MutantCoverage.FILE_PROPERTY);
        System.clearProperty(MutantCoverage.CURRENT_TEST_PROPERTY);
        auditLog.clear();
    }

    @Test
    void skipsMethodBindingWhenActiveMutantTargetsIt() {
        assertThat(bean.greet("  hello  ")).isEqualTo("hello");

        System.setProperty(ActiveMutant.PROPERTY,
                InterceptedBean.class.getName() + "#greet:" + TrimResult.class.getName());

        assertThat(bean.greet("  hello  ")).isEqualTo("  hello  ");
    }

    @Test
    void skippingOneBindingLeavesOtherBindingsOnTheSameMethodActive() {
        assertThat(bean.tagged("  item  ")).isEqualTo("item");
        assertThat(auditLog.entries()).containsExactly("tagged");

        auditLog.clear();
        System.setProperty(ActiveMutant.PROPERTY,
                InterceptedBean.class.getName() + "#tagged:" + TrimResult.class.getName());

        assertThat(bean.tagged("  item  ")).isEqualTo("  item  ");
        assertThat(auditLog.entries()).containsExactly("tagged");
    }

    @Test
    void theBindingOfTheClassAndTheOneOfTheMethodApplyWithoutEachOther() {
        assertThat(classLevelBean.inheritedAction()).isEqualTo("inherited");
        assertThat(classLevelBean.ownAction()).isEqualTo("own");
        assertThat(auditLog.entries()).containsExactly("inheritedAction", "ownAction");

        auditLog.clear();
        System.setProperty(ActiveMutant.PROPERTY,
                ClassLevelBean.class.getName() + ":" + AuditCall.class.getName());

        assertThat(classLevelBean.inheritedAction()).isEqualTo("inherited");
        assertThat(classLevelBean.ownAction()).isEqualTo("own");
        assertThat(auditLog.entries()).containsExactly("ownAction");

        auditLog.clear();
        System.setProperty(ActiveMutant.PROPERTY,
                ClassLevelBean.class.getName() + "#ownAction:" + AuditCall.class.getName());

        assertThat(classLevelBean.inheritedAction()).isEqualTo("inherited");
        assertThat(classLevelBean.ownAction()).isEqualTo("own");
        assertThat(auditLog.entries()).containsExactly("inheritedAction", "ownAction");
    }

    @Test
    void recordsCoverageForMethodAndClassBindings(@TempDir Path tempDir) throws IOException {
        Path coverage = tempDir.resolve("coverage.tsv");
        System.setProperty(MutantCoverage.FILE_PROPERTY, coverage.toString());
        System.setProperty(MutantCoverage.CURRENT_TEST_PROPERTY, SwitchableInterceptorBindingTest.class.getName());

        bean.greet("test");
        classLevelBean.inheritedAction();

        List<String> lines = Files.readAllLines(coverage, StandardCharsets.UTF_8);
        assertThat(lines).contains(
                SwitchableInterceptorBindingTest.class.getName() + "\t" + InterceptedBean.class.getName() + "#greet",
                SwitchableInterceptorBindingTest.class.getName() + "\t" + ClassLevelBean.class.getName()
                        + "#inheritedAction",
                SwitchableInterceptorBindingTest.class.getName() + "\t" + ClassLevelBean.class.getName());
    }

    @InterceptorBinding
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ ElementType.TYPE, ElementType.METHOD })
    public @interface TrimResult {
    }

    @InterceptorBinding
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ ElementType.TYPE, ElementType.METHOD })
    public @interface AuditCall {
    }

    @ApplicationScoped
    public static class AuditLog {

        private final List<String> entries = new CopyOnWriteArrayList<>();

        void record(String method) {
            entries.add(method);
        }

        List<String> entries() {
            return List.copyOf(entries);
        }

        void clear() {
            entries.clear();
        }
    }

    @TrimResult
    @Interceptor
    @Priority(Interceptor.Priority.APPLICATION)
    public static class TrimResultInterceptor {

        @AroundInvoke
        Object trim(InvocationContext context) throws Exception {
            Object result = context.proceed();
            return result instanceof String s ? s.trim() : result;
        }
    }

    @AuditCall
    @Interceptor
    @Priority(Interceptor.Priority.APPLICATION + 10)
    public static class AuditCallInterceptor {

        @Inject
        AuditLog auditLog;

        @AroundInvoke
        Object audit(InvocationContext context) throws Exception {
            auditLog.record(context.getMethod().getName());
            return context.proceed();
        }
    }

    @ApplicationScoped
    public static class InterceptedBean {

        @TrimResult
        public String greet(String text) {
            return text;
        }

        @TrimResult
        @AuditCall
        public String tagged(String text) {
            return text;
        }
    }

    @AuditCall
    @ApplicationScoped
    public static class ClassLevelBean {

        public String inheritedAction() {
            return "inherited";
        }

        @AuditCall
        public String ownAction() {
            return "own";
        }
    }
}
