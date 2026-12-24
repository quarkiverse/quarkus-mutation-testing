package io.quarkiverse.mutationtesting.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

/**
 * Tells the application which test class is running, for {@link MutantCoverage}, records how every
 * test ended, for {@link MutantResults}, and sums up the mutation report when the tests are over. JUnit
 * finds this listener through the service loader whenever the extension is on the test class path.
 */
public class CurrentTestListener implements TestExecutionListener {

    private final Map<String, Started> started = new ConcurrentHashMap<>();

    @Override
    public void executionStarted(TestIdentifier testIdentifier) {
        if (!testIdentifier.isTest()) {
            return;
        }
        MethodSource source = methodOf(testIdentifier);
        if (source == null) {
            return;
        }
        System.setProperty(MutantCoverage.CURRENT_TEST_PROPERTY, source.getClassName());
        if (MutantResults.isRecording()) {
            started.put(testIdentifier.getUniqueId(),
                    new Started(ActiveMutant.current(), System.nanoTime()));
        }
    }

    @Override
    public void executionFinished(TestIdentifier testIdentifier, TestExecutionResult testExecutionResult) {
        String status = testExecutionResult.getStatus().name();
        if (!testIdentifier.isTest()) {
            if (testExecutionResult.getStatus() == TestExecutionResult.Status.FAILED) {
                testIdentifier.getSource()
                        .filter(ClassSource.class::isInstance)
                        .map(ClassSource.class::cast)
                        .ifPresent(source -> MutantResults.finished(ActiveMutant.current(),
                                source.getClassName(), "", status, 0));
            }
            return;
        }
        System.clearProperty(MutantCoverage.CURRENT_TEST_PROPERTY);
        Started start = started.remove(testIdentifier.getUniqueId());
        MethodSource source = methodOf(testIdentifier);
        if (start != null && source != null) {
            MutantResults.finished(start.mutant, source.getClassName(), source.getMethodName(), status,
                    (System.nanoTime() - start.nanos) / 1_000_000);
        }
    }

    @Override
    public void testPlanExecutionFinished(TestPlan testPlan) {
        OneJvmPerRun.planFinished();
        System.clearProperty(MutantInvocations.RUN_STARTED_PROPERTY);
        String thresholdFailure = System.clearProperty(MutantInvocations.THRESHOLD_FAILURE_PROPERTY);
        String pitXml = System.clearProperty(MutantInvocations.PIT_XML_PROPERTY);
        Set<String> formats = parseFormats(System.clearProperty(MutantInvocations.REPORT_FORMATS_PROPERTY));
        String report = System.clearProperty(MutantInvocations.REPORT_PROPERTY);
        if (report == null) {
            System.clearProperty(MutantInvocations.MARK_LIKELY_EQUIVALENT_PROPERTY);
            return;
        }
        MutantInvocations.forgetTheCoverageNextTo(Path.of(report));
        if (!Files.exists(Path.of(report))) {
            System.clearProperty(MutantInvocations.MARK_LIKELY_EQUIVALENT_PROPERTY);
            return;
        }
        try {
            List<MutationReport.Entry> entries = MutantInvocations.finalizeLikelyEquivalent(Path.of(report));
            if (formats.contains("console")) {
                Path nonRepeatableTests = Path.of(report).resolveSibling(MutantInvocations.NON_REPEATABLE_TESTS_FILE);
                for (String line : MutationReport.summary(entries,
                        Files.exists(nonRepeatableTests) ? Files.readAllLines(nonRepeatableTests) : List.of())) {
                    System.out.println(line);
                }
            }
            if (formats.contains("xml")) {
                Path sources = Path.of(report).resolveSibling(PitXmlReport.SOURCES_FILE);
                Path coverage = MutantInvocations.coverageNextTo(Path.of(report));
                List<String> xml = PitXmlReport.lines(entries,
                        Files.exists(sources) ? Files.readAllLines(sources) : List.of(),
                        Files.exists(coverage) ? Files.readAllLines(coverage) : List.of());
                if (pitXml != null && !pitXml.isBlank()) {
                    xml = PitXmlReport.merge(xml, Path.of(pitXml));
                }
                Files.write(Path.of(report).resolveSibling(PitXmlReport.FILE), xml);
            }
            if (thresholdFailure != null) {
                System.out.println(thresholdFailure);
            }
            if (formats.contains("console")) {
                System.out.println("Mutation report: " + report);
            }
        } catch (IOException e) {
            System.out.println("Could not read the mutation report in " + report + ": " + e);
        } finally {
            System.clearProperty(MutantInvocations.MARK_LIKELY_EQUIVALENT_PROPERTY);
        }
    }

    private static Set<String> parseFormats(String value) {
        if (value == null) {
            return Set.of("console", "xml");
        }
        Set<String> formats = new LinkedHashSet<>();
        for (String part : value.split(",")) {
            String trimmed = part.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) {
                formats.add(trimmed);
            }
        }
        return formats;
    }

    private static MethodSource methodOf(TestIdentifier testIdentifier) {
        return testIdentifier.getSource()
                .filter(MethodSource.class::isInstance)
                .map(MethodSource.class::cast)
                .orElse(null);
    }

    private record Started(String mutant, long nanos) {
    }
}
