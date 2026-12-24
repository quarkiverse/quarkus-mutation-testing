package io.quarkiverse.mutationtesting.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.MutationReport;
import io.quarkiverse.mutationtesting.runtime.MutationRun;
import io.quarkiverse.mutationtesting.runtime.Switchability;

public class OneJvmPerRunTest {

    static final String REPORT = "target/one-jvm-per-run-test/mutations.tsv";

    private static final Path RUNNING = Path.of(REPORT).resolveSibling("running");

    private static final String JAVA_COMMAND = "sun.java.command";

    private static final Mutant SAVE = new Mutant("org.acme.Ledger", "save", "()V", "jakarta.transaction.Transactional",
            ActiveMutant.ON_METHOD);

    private final String javaCommand = System.getProperty(JAVA_COMMAND);

    private Path mutantsOfTheApplication;

    @BeforeEach
    void startWithoutARun() throws IOException, URISyntaxException {
        mutantsOfTheApplication = Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI())
                .resolve(MutationReport.MUTANTS_RESOURCE);
        MutationReport.write(mutantsOfTheApplication,
                MutationReport.of(Map.of(SAVE, Switchability.SWITCHABLE)).entries());
        Files.deleteIfExists(Path.of(REPORT));
        for (Path claim : claims()) {
            Files.delete(claim);
        }
        forgetFinishedPlans();
        System.setProperty(JAVA_COMMAND, "com.example.TestRunner");
    }

    @AfterEach
    void restore() throws IOException {
        System.setProperty(JAVA_COMMAND, javaCommand);
        forgetFinishedPlans();
        Files.deleteIfExists(mutantsOfTheApplication);
    }

    @Test
    void anotherLivingJvmOfTheSameBuildStopsTheRun() throws IOException {
        assertThat(failuresOf(FirstCase.class)).isEmpty();
        assertThat(Path.of(REPORT)).exists();
        Path other = claimOf(ProcessHandle.current().parent().orElseThrow());

        assertThat(failuresOf(FirstCase.class)).singleElement().asString().contains("forkCount=1", "maxParallelForks=1");

        assertThat(Path.of(REPORT)).doesNotExist();
        assertThat(other).isNotEmptyFile();
    }

    @Test
    void aJvmThatWasToldAboutAnotherOneStopsTheRunAfterTheOtherIsGone() throws IOException {
        failuresOf(FirstCase.class);
        Files.writeString(claims().get(0), "shared");

        assertThat(failuresOf(FirstCase.class)).singleElement().asString().contains("forkCount=1");
        assertThat(Path.of(REPORT)).doesNotExist();
    }

    @Test
    void aJvmThatIsOverIsAnEarlierRun() throws IOException {
        failuresOf(FirstCase.class);
        String launcher = claims().get(0).getFileName().toString().split("-")[2];
        Path over = Files.createFile(RUNNING.resolve(ProcessHandle.current().pid() + "-0-" + launcher));

        assertThat(failuresOf(FirstCase.class)).isEmpty();
        assertThat(over).doesNotExist();
    }

    @Test
    void surefireThatGivesAnotherTestClassToAJvmInALaterPlanStopsTheRun() {
        System.setProperty(JAVA_COMMAND, "/tmp/surefire/surefirebooter-20260101000000000_3.jar");

        assertThat(failuresOf(FirstCase.class)).isEmpty();
        assertThat(failuresOf(FirstCase.class)).as("the tests that failed run again").isEmpty();
        assertThat(failuresOf(SecondCase.class)).singleElement().asString().contains("forkCount=1");
        assertThat(Path.of(REPORT)).doesNotExist();
    }

    @Test
    void continuousTestingRunsOtherTestClassesInLaterPlans() {
        assertThat(failuresOf(FirstCase.class)).isEmpty();
        assertThat(failuresOf(SecondCase.class)).isEmpty();
    }

    private static Path claimOf(ProcessHandle process) throws IOException {
        String launcher = claims().get(0).getFileName().toString().split("-")[2];
        long started = process.info().startInstant().orElseThrow().toEpochMilli();
        return Files.createFile(RUNNING.resolve(process.pid() + "-" + started + "-" + launcher));
    }

    private static List<Path> claims() throws IOException {
        if (!Files.exists(RUNNING)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(RUNNING)) {
            return files.toList();
        }
    }

    private static void forgetFinishedPlans() {
        System.clearProperty("io.quarkiverse.mutationtesting.finished-classes." + REPORT);
    }

    private static List<Throwable> failuresOf(Class<?> testClass) {
        SummaryGeneratingListener summary = new SummaryGeneratingListener();
        LauncherFactory.create(LauncherConfig.builder().enableLauncherSessionListenerAutoRegistration(false).build())
                .execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(testClass)).build(), summary);
        return summary.getSummary().getFailures().stream().map(failure -> failure.getException()).toList();
    }

    @MutationRun(report = REPORT)
    static class FirstCase {

        @Test
        void passes() {
        }
    }

    @MutationRun(report = REPORT)
    static class SecondCase {

        @Test
        void passes() {
        }
    }
}
