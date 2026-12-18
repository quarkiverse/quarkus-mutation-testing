package io.quarkiverse.mutationtesting.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.MutantCoverage;
import io.quarkus.test.QuarkusExtensionTest;

public class SwitchableMethodBodyTest {

    @RegisterExtension
    static final QuarkusExtensionTest unitTest = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClass(MethodBodySampleBean.class))
            .overrideConfigKey("quarkus.mutation-testing.mutators.method-body", "true");

    @Inject
    MethodBodySampleBean bean;

    @AfterEach
    void reset() {
        System.clearProperty(ActiveMutant.PROPERTY);
        System.clearProperty(MutantCoverage.FILE_PROPERTY);
        System.clearProperty(MutantCoverage.CURRENT_TEST_PROPERTY);
        bean.reset();
    }

    @Test
    void replacesMethodBodiesWithFixedValuesWhenActiveMutantMatches() {
        String beanName = MethodBodySampleBean.class.getName();

        bean.perform();
        assertThat(bean.sideEffects()).isEqualTo(1);
        System.setProperty(ActiveMutant.PROPERTY, beanName + "#perform:method-body(void)");
        bean.perform();
        assertThat(bean.sideEffects()).isEqualTo(1);

        assertThat(bean.isValid("ok")).isTrue();
        System.setProperty(ActiveMutant.PROPERTY, beanName + "#isValid:method-body(false)");
        assertThat(bean.isValid("ok")).isFalse();

        assertThat(bean.count(2, 3)).isEqualTo(5);
        System.setProperty(ActiveMutant.PROPERTY, beanName + "#count:method-body(0)");
        assertThat(bean.count(2, 3)).isZero();

        assertThat(bean.greet("world")).isEqualTo("Hello, world");
        System.setProperty(ActiveMutant.PROPERTY, beanName + "#greet:method-body(null)");
        assertThat(bean.greet("world")).isNull();

        assertThat(bean.items()).containsExactly("a", "b");
        System.setProperty(ActiveMutant.PROPERTY, beanName + "#items:method-body(empty)");
        assertThat(bean.items()).isEmpty();

        assertThat(bean.find("x")).isEqualTo(Optional.of("found-x"));
        System.setProperty(ActiveMutant.PROPERTY, beanName + "#find:method-body(empty)");
        assertThat(bean.find("x")).isEmpty();

        assertThat(bean.greetAsync("world").await().indefinitely()).isEqualTo("Async, world");
        System.setProperty(ActiveMutant.PROPERTY, beanName + "#greetAsync:method-body(null)");
        assertThat(bean.greetAsync("world").await().indefinitely()).isNull();

        assertThat(bean.stage("world").toCompletableFuture().join()).isEqualTo("Stage, world");
        System.setProperty(ActiveMutant.PROPERTY, beanName + "#stage:method-body(null)");
        assertThat(bean.stage("world").toCompletableFuture().join()).isNull();
    }

    @Test
    void recordsCoverageForReachedMethodBody(@TempDir Path tempDir) throws IOException {
        Path coverage = tempDir.resolve("coverage.tsv");
        System.setProperty(MutantCoverage.FILE_PROPERTY, coverage.toString());
        System.setProperty(MutantCoverage.CURRENT_TEST_PROPERTY, SwitchableMethodBodyTest.class.getName());

        bean.count(1, 2);

        List<String> lines = Files.readAllLines(coverage, StandardCharsets.UTF_8);
        assertThat(lines).contains(
                SwitchableMethodBodyTest.class.getName() + "\t" + MethodBodySampleBean.class.getName() + "#count");
    }
}
