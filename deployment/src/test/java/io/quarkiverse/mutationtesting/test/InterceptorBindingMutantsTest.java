package io.quarkiverse.mutationtesting.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.MutationReport;
import io.quarkiverse.mutationtesting.runtime.MutationReport.Entry;
import io.quarkiverse.mutationtesting.runtime.MutationReport.Status;
import io.quarkiverse.mutationtesting.test.discovery.InterceptedService;
import io.quarkus.test.QuarkusExtensionTest;

/**
 * Switches the mutants that the build of the application lists, and not names written in the test, so that a
 * binding that is not discovered is noticed.
 */
public class InterceptorBindingMutantsTest {

    @RegisterExtension
    static final QuarkusExtensionTest unitTest = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClass(InterceptedService.class)
                    .addClasses(InterceptedService.class.getDeclaredClasses()))
            .overrideConfigKey("quarkus.mutation-testing.enabled", "true")
            .overrideConfigKey("quarkus.mutation-testing.report.directory", "interceptor-binding-mutants");

    @Inject
    InterceptedService service;

    @Inject
    InterceptedService.OnClass onClass;

    @AfterEach
    void switchOff() {
        System.clearProperty(ActiveMutant.PROPERTY);
    }

    @Test
    void everyBindingOfTheApplicationIsListed() throws IOException {
        assertThat(mutants()).extracting(entry -> entry.mutant().name().replaceAll("[\\w.]+\\.", "") + " " + entry.status())
                .containsExactly(
                        "InterceptedService#direct:InterceptedService$Trimmed NO_COVERAGE",
                        "InterceptedService#directAndTransitive:InterceptedService$Cleaned NO_COVERAGE",
                        "InterceptedService#directAndTransitive:InterceptedService$Trimmed NO_COVERAGE",
                        "InterceptedService#transitive:InterceptedService$Cleaned NO_COVERAGE",
                        "InterceptedService$OnClass:InterceptedService$Suffixed NO_COVERAGE",
                        "InterceptedService$OnClass#different:InterceptedService$Suffixed NOT_SWITCHED",
                        "InterceptedService$OnClass#same:InterceptedService$Suffixed NO_COVERAGE");
    }

    @Test
    void aBindingIsTakenAway() throws IOException {
        assertThat(service.direct(" a ")).isEqualTo("a");

        switchOn("direct", InterceptedService.Trimmed.class);

        assertThat(service.direct(" a ")).isEqualTo(" a ");
    }

    @Test
    void theInterceptorOfATransitiveBindingIsSkippedWithTheBindingThatBringsIt() throws IOException {
        assertThat(service.transitive(" a ")).isEqualTo("a");

        switchOn("transitive", InterceptedService.Cleaned.class);

        assertThat(service.transitive(" a ")).isEqualTo(" a ");
    }

    @Test
    void anInterceptorThatAnotherBindingStillBringsIsNotSkipped() throws IOException {
        switchOn("directAndTransitive", InterceptedService.Cleaned.class);
        assertThat(service.directAndTransitive(" a ")).isEqualTo("a");

        switchOn("directAndTransitive", InterceptedService.Trimmed.class);
        assertThat(service.directAndTransitive(" a ")).isEqualTo("a");
    }

    @Test
    void theBindingOfTheClassAppliesWithoutTheOneOfTheMethod() throws IOException {
        switchOn("same", InterceptedService.Suffixed.class);

        assertThat(onClass.same("a")).isEqualTo("a!");
    }

    @Test
    void theBindingOfTheClassIsTakenAwayFromTheMethodsWithoutTheirOwn() throws IOException {
        switchOn("", InterceptedService.Suffixed.class);

        assertThat(onClass.inherited("a")).isEqualTo("a");
        assertThat(onClass.same("a")).isEqualTo("a!");
        assertThat(onClass.different("a")).isEqualTo("a?");
    }

    private static void switchOn(String method, Class<?> binding) throws IOException {
        assertThat(mutants()).filteredOn(entry -> entry.status() != Status.NOT_SWITCHED
                && entry.mutant().methodName().equals(method) && entry.mutant().annotation().equals(binding.getName()))
                .singleElement()
                .satisfies(entry -> System.setProperty(ActiveMutant.PROPERTY, entry.mutant().name()));
    }

    private static List<Entry> mutants() throws IOException {
        try (InputStream resource = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(MutationReport.MUTANTS_RESOURCE)) {
            return MutationReport.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
        }
    }
}
