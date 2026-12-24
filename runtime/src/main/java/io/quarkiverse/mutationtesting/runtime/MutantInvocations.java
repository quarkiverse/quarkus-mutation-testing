package io.quarkiverse.mutationtesting.runtime;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.extension.AfterClassTemplateInvocationCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeClassTemplateInvocationCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ClassTemplateInvocationContext;
import org.junit.jupiter.api.extension.ClassTemplateInvocationContextProvider;
import org.junit.jupiter.api.extension.DynamicTestInvocationContext;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.LifecycleMethodExecutionExceptionHandler;
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler;
import org.junit.platform.commons.support.AnnotationSupport;
import org.opentest4j.AssertionFailedError;
import org.opentest4j.TestAbortedException;

import io.quarkiverse.mutationtesting.runtime.MutationReport.Entry;
import io.quarkiverse.mutationtesting.runtime.MutationReport.Status;

/**
 * Repeats a test class marked with {@link MutationRun}: once without a mutant, once for every mutant that
 * the tests of the class reached in that first repetition and that no earlier class killed, and once more
 * without a mutant.
 * <p>
 * JUnit asks for a repetition only when the one before it is over, so the mutants are chosen from what the
 * first repetition reached. A test that fails with a mutant is not reported as failed, it is written to
 * the report as the test that killed the mutant. The last repetition tells which tests fail when they run
 * again in the same application, whatever the mutant, so that they do not count as kills.
 * <p>
 * The report file and system properties carry what the test classes found, and when the first of them
 * started, from one class to the next, because test classes that use different test profiles do not share a
 * class loader.
 */
public class MutantInvocations implements ClassTemplateInvocationContextProvider {

    /**
     * The report file of the run in progress, for the test classes that come next and for
     * {@link CurrentTestListener}.
     */
    public static final String REPORT_PROPERTY = "io.quarkiverse.mutationtesting.report-file";

    /**
     * Path to a PIT {@code mutations.xml} file or report directory to merge when the run ends.
     */
    public static final String PIT_XML_PROPERTY = "io.quarkiverse.mutationtesting.pit-xml";

    /**
     * The file next to the report that names the tests that passed before the mutants and failed after
     * them, one in every line.
     */
    public static final String NON_REPEATABLE_TESTS_FILE = "non-repeatable-tests.txt";

    /**
     * When set, only the mutant with this {@link Mutant#name()} is tried, and the results of the other
     * mutants in the report are left as they were.
     */
    public static final String ONLY_MUTANT_PROPERTY = "io.quarkiverse.mutationtesting.only-mutant";

    /**
     * When set, only the mutants of the named classes (separated by commas) are tried, and the results of
     * the other mutants in the report are left as they were.
     */
    public static final String ONLY_CLASSES_PROPERTY = "io.quarkiverse.mutationtesting.only-classes";

    /**
     * When the first test class of the run in progress started, as {@link System#nanoTime()} gives it, for
     * the time budget of the run.
     */
    static final String RUN_STARTED_PROPERTY = "io.quarkiverse.mutationtesting.run-started";

    /**
     * Why the result of the run in progress fails it, for {@link CurrentTestListener} to say it with the
     * summary. Continuous testing does not report a failure that is not the failure of a test class.
     */
    static final String THRESHOLD_FAILURE_PROPERTY = "io.quarkiverse.mutationtesting.threshold-failure";

    static final String MARK_LIKELY_EQUIVALENT_PROPERTY = "io.quarkiverse.mutationtesting.mark-likely-equivalent";

    public static final String REPORT_FORMATS_PROPERTY = "io.quarkiverse.mutationtesting.report-formats";

    /**
     * Named with a string, and not with this class, because the test classes of different test profiles do
     * not see the same class.
     */
    private static final ExtensionContext.Namespace THRESHOLDS = ExtensionContext.Namespace
            .create("io.quarkiverse.mutationtesting.thresholds");

    /**
     * Ends a run of the tests, so that the next one in the same JVM, as in continuous testing, starts its
     * coverage again and does not go on from this report.
     */
    static void forgetTheCoverageNextTo(Path reportFile) {
        if (coverageNextTo(reportFile).toString().equals(System.getProperty(MutantCoverage.FILE_PROPERTY))) {
            System.clearProperty(MutantCoverage.FILE_PROPERTY);
        }
        if (txActivityNextTo(reportFile).toString().equals(System.getProperty(MutantCoverage.TX_ACTIVITY_FILE_PROPERTY))) {
            System.clearProperty(MutantCoverage.TX_ACTIVITY_FILE_PROPERTY);
        }
    }

    /**
     * JUnit closes what the store of its root context holds when every test class is over, which is the
     * only moment of a run of the tests in which the result is known and a failure is still reported. The
     * failure then shows up as a failed test of the engine.
     */
    private static void failWhenTheResultIsBelow(Thresholds thresholds, boolean failOnNonRepeatable,
            Path reportFile) {
        if (!reportFile.toString().equals(System.getProperty(REPORT_PROPERTY)) || !Files.exists(reportFile)) {
            return;
        }
        try {
            List<Entry> entries = finalizeLikelyEquivalent(reportFile);
            List<String> failures = new ArrayList<>();
            thresholds.failure(entries).ifPresent(failures::add);
            if (failOnNonRepeatable) {
                Path nonRepeatableFile = reportFile.resolveSibling(NON_REPEATABLE_TESTS_FILE);
                if (Files.exists(nonRepeatableFile)) {
                    List<String> nonRepeatable = Files.readAllLines(nonRepeatableFile, StandardCharsets.UTF_8);
                    if (!nonRepeatable.isEmpty()) {
                        failures.add("Mutation testing: " + nonRepeatable.size()
                                + " non-repeatable " + (nonRepeatable.size() == 1 ? "test" : "tests")
                                + " failed to repeat cleanly: " + String.join(", ", nonRepeatable) + ".");
                    }
                }
            }
            if (!failures.isEmpty()) {
                String reason = String.join(" ", failures);
                System.setProperty(THRESHOLD_FAILURE_PROPERTY, reason);
                throw new AssertionFailedError(reason);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the mutation report in " + reportFile, e);
        }
    }

    static List<Entry> finalizeLikelyEquivalent(Path reportFile) throws IOException {
        List<Entry> entries = MutationReport.read(reportFile);
        if (!Boolean.parseBoolean(System.getProperty(MARK_LIKELY_EQUIVALENT_PROPERTY, "true"))
                || System.getProperty(ONLY_MUTANT_PROPERTY) != null
                || System.getProperty(ONLY_CLASSES_PROPERTY) != null) {
            return entries;
        }
        Path activityFile = txActivityNextTo(reportFile);
        if (!Files.exists(activityFile)) {
            return entries;
        }
        List<String> activityLines = Files.readAllLines(activityFile, StandardCharsets.UTF_8);
        Set<String> observed = MutantCoverage.transactionObservedTargets(activityLines);
        Set<String> txWork = MutantCoverage.transactionWorkTargets(activityLines);
        List<Entry> updated = MutationReport.markLikelyEquivalent(entries, observed, txWork);
        if (!updated.equals(entries)) {
            MutationReport.write(reportFile, updated);
        }
        return updated;
    }

    static Path coverageNextTo(Path reportFile) {
        return reportFile.resolveSibling("coverage.tsv");
    }

    static Path txActivityNextTo(Path reportFile) {
        return reportFile.resolveSibling("transaction-activity.tsv");
    }

    @Override
    public boolean supportsClassTemplate(ExtensionContext context) {
        return AnnotationSupport.isAnnotated(context.getRequiredTestClass(), MutationRun.class);
    }

    @Override
    public Stream<ClassTemplateInvocationContext> provideClassTemplateInvocationContexts(ExtensionContext context) {
        Class<?> testClass = context.getRequiredTestClass();
        MutationRun run = AnnotationSupport.findAnnotation(testClass, MutationRun.class).orElseThrow();
        Path reportPath = Path.of(run.report());
        OneJvmPerRun.joinedBy(testClass.getName(), reportPath);
        if (!run.pitXml().isEmpty()) {
            System.setProperty(PIT_XML_PROPERTY, run.pitXml());
        }
        System.setProperty(MARK_LIKELY_EQUIVALENT_PROPERTY, Boolean.toString(run.markLikelyEquivalent()));
        System.setProperty(REPORT_FORMATS_PROPERTY, run.reportFormats());
        if (run.markLikelyEquivalent()) {
            Path activityFile = txActivityNextTo(reportPath);
            if (!reportPath.toString().equals(System.getProperty(REPORT_PROPERTY))) {
                try {
                    Files.deleteIfExists(activityFile);
                } catch (IOException e) {
                    throw new UncheckedIOException("Could not reset transaction activity in " + activityFile, e);
                }
            }
            System.setProperty(MutantCoverage.TX_ACTIVITY_FILE_PROPERTY, activityFile.toString());
        }
        boolean failOnNonRepeatable = "fail".equalsIgnoreCase(run.nonRepeatableTests());
        Thresholds thresholds = new Thresholds(run.failUnder(), run.failOnUncovered());
        if ((thresholds.areSet() || failOnNonRepeatable) && System.getProperty(ONLY_MUTANT_PROPERTY) == null
                && System.getProperty(ONLY_CLASSES_PROPERTY) == null) {
            context.getRoot().getStore(THRESHOLDS).computeIfAbsent(THRESHOLDS,
                    key -> (AutoCloseable) () -> failWhenTheResultIsBelow(thresholds, failOnNonRepeatable,
                            reportPath));
        }
        Repetitions repetitions = new Repetitions(testClass, reportPath,
                new RunLimit(run.maxMutants(), run.timeBudgetMillis()), run.confirmKills());
        return StreamSupport.stream(Spliterators.spliteratorUnknownSize(repetitions, Spliterator.ORDERED), false);
    }

    private static final class Repetitions implements Iterator<ClassTemplateInvocationContext> {

        private final Class<?> testClass;
        private final Path reportFile;
        private final Path coverageFile;
        private final RunLimit limit;
        private final boolean confirmKills;
        private final long runStarted;
        private final String onlyMutant;
        private final Set<String> onlyClasses;
        private final List<Entry> mutants;
        private final Set<String> failedBeforeTheMutants = ConcurrentHashMap.newKeySet();
        private final Set<String> failedAfterTheMutants = ConcurrentHashMap.newKeySet();
        private final Set<String> intermittentFailures = ConcurrentHashMap.newKeySet();
        private final Map<Mutant, Set<String>> failedWithMutant = new LinkedHashMap<>();
        private final Map<Mutant, Set<String>> confirmationFailures = new LinkedHashMap<>();
        private final Map<String, Set<String>> testsReaching = new HashMap<>();
        private final List<Mutant> notRun = new ArrayList<>();
        private final Deque<Mutant> toConfirm = new ArrayDeque<>();
        private final Set<Mutant> confirmed = new HashSet<>();
        private Deque<Mutant> reached;
        private boolean started;
        private boolean finished;

        Repetitions(Class<?> testClass, Path reportFile, RunLimit limit, boolean confirmKills) {
            this.testClass = testClass;
            this.reportFile = reportFile;
            this.limit = limit;
            this.confirmKills = confirmKills;
            this.runStarted = runStarted();
            this.onlyMutant = System.getProperty(ONLY_MUTANT_PROPERTY);
            this.onlyClasses = parseClasses(System.getProperty(ONLY_CLASSES_PROPERTY));
            this.mutants = mutantsOfTheApplication(testClass);
            this.coverageFile = coverageFile(reportFile);
        }

        @Override
        public boolean hasNext() {
            if (!started) {
                return true;
            }
            if (reached == null) {
                return false;
            }
            leaveOutTheMutantsThatAreOverTheTimeBudget();
            return !reached.isEmpty() || !toConfirm.isEmpty() || (!failedWithMutant.isEmpty() && !finished);
        }

        @Override
        public ClassTemplateInvocationContext next() {
            if (!started) {
                started = true;
                return repetition("without a mutant", new Repetition(null, false, false));
            }
            Mutant pendingConfirm = toConfirm.poll();
            if (pendingConfirm != null) {
                confirmed.add(pendingConfirm);
                return repetition(pendingConfirm.name() + " (confirm)", new Repetition(pendingConfirm, false, true));
            }
            Mutant mutant = reached.poll();
            if (mutant != null) {
                failedWithMutant.put(mutant, ConcurrentHashMap.newKeySet());
                return repetition(mutant.name(), new Repetition(mutant, false, false));
            }
            finished = true;
            return repetition("without a mutant, again", new Repetition(null, true, false));
        }

        private static ClassTemplateInvocationContext repetition(String name, Repetition repetition) {
            return new ClassTemplateInvocationContext() {
                @Override
                public String getDisplayName(int invocationIndex) {
                    return name;
                }

                @Override
                public List<Extension> getAdditionalExtensions() {
                    return List.of(repetition);
                }
            };
        }

        /**
         * JUnit asks whether there is a next repetition when the one before it is over, so this is where
         * the time that the run took so far is looked at.
         */
        private void leaveOutTheMutantsThatAreOverTheTimeBudget() {
            if (onlyMutant != null || reached.isEmpty()
                    || !limit.isOver((System.nanoTime() - runStarted) / 1_000_000)) {
                return;
            }
            notRun.addAll(reached);
            reached.clear();
            if (failedWithMutant.isEmpty() && toConfirm.isEmpty()) {
                report();
            }
        }

        private void chooseTheMutantsThatTheTestsReached() {
            String nested = testClass.getName() + "$";
            for (String line : readLines(coverageFile)) {
                String[] columns = line.split("\t", 3);
                if (columns.length < 2 || !columns[0].equals(testClass.getName()) && !columns[0].startsWith(nested)) {
                    continue;
                }
                testsReaching.computeIfAbsent(columns[1], method -> new TreeSet<>())
                        .add(columns.length < 3 ? columns[0] : columns[2]);
            }
            Set<Mutant> killed = new HashSet<>();
            Set<Mutant> tried = new HashSet<>();
            for (Entry entry : foundByTheTestClassesBefore()) {
                if (entry.status() == Status.KILLED) {
                    killed.add(entry.mutant());
                }
                if (entry.status() == Status.KILLED || entry.status() == Status.SURVIVED
                        || entry.status() == Status.UNDECIDED) {
                    tried.add(entry.mutant());
                }
            }
            List<Mutant> reachedByTheTests = new ArrayList<>();
            for (Entry entry : mutants) {
                if (entry.status() != Status.NOT_SWITCHED
                        && entry.status() != Status.SUPPRESSED
                        && isSelected(entry.mutant())
                        && testsReaching.containsKey(entry.mutant().method())
                        && !killed.contains(entry.mutant())) {
                    reachedByTheTests.add(entry.mutant());
                }
            }
            if (onlyMutant != null) {
                reached = new ArrayDeque<>(reachedByTheTests);
            } else {
                reached = new ArrayDeque<>(limit.within(reachedByTheTests, tried));
                reachedByTheTests.removeAll(reached);
                notRun.addAll(reachedByTheTests);
            }
            if (reached.isEmpty()) {
                report();
            }
        }

        /**
         * The report of the run in progress. A mutant that it has as killed stays killed whatever this class
         * finds out, so it is not tried again.
         */
        private List<Entry> foundByTheTestClassesBefore() {
            synchronized (MutantInvocations.class) {
                if (!reportFile.toString().equals(System.getProperty(REPORT_PROPERTY)) || !Files.exists(reportFile)) {
                    return List.of();
                }
                return read(reportFile);
            }
        }

        private void report() {
            Set<String> failedWithoutMutant = new TreeSet<>(failedBeforeTheMutants);
            failedWithoutMutant.addAll(failedAfterTheMutants);
            failedWithoutMutant.addAll(intermittentFailures);
            Set<String> nonRepeatable = new TreeSet<>(failedAfterTheMutants);
            nonRepeatable.addAll(intermittentFailures);
            nonRepeatable.removeAll(failedBeforeTheMutants);
            Path nonRepeatableFile = reportFile.resolveSibling(NON_REPEATABLE_TESTS_FILE);
            synchronized (MutantInvocations.class) {
                boolean firstClassOfTheRun = !reportFile.toString().equals(System.getProperty(REPORT_PROPERTY));
                MutationReport report;
                if (!firstClassOfTheRun && Files.exists(reportFile)) {
                    report = MutationReport.of(read(reportFile));
                } else if (isSubsetRun()) {
                    report = reportForSelectedMutants(mutants, Files.exists(reportFile) ? read(reportFile) : List.of());
                } else {
                    report = MutationReport.of(mutants);
                }
                for (Map.Entry<Mutant, Set<String>> failed : failedWithMutant.entrySet()) {
                    Mutant mutant = failed.getKey();
                    report.add(MutationReport.verdict(mutant, testsReaching.getOrDefault(mutant.method(), Set.of()),
                            failed.getValue(), failedWithoutMutant));
                }
                for (Mutant mutant : notRun) {
                    report.add(MutationReport.notRun(mutant, testsReaching.getOrDefault(mutant.method(), Set.of())));
                }
                try {
                    MutationReport.write(reportFile, report.entries());
                    if (firstClassOfTheRun) {
                        Files.deleteIfExists(nonRepeatableFile);
                    }
                    if (!nonRepeatable.isEmpty()) {
                        Files.write(nonRepeatableFile, nonRepeatable, StandardCharsets.UTF_8,
                                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException("Could not write the mutation report to " + reportFile, e);
                }
                System.setProperty(REPORT_PROPERTY, reportFile.toString());
                OneJvmPerRun.check(reportFile);
            }
        }

        private boolean isSelected(Mutant mutant) {
            if (onlyMutant != null && !onlyMutant.equals(mutant.name())) {
                return false;
            }
            return onlyClasses == null || onlyClasses.contains(mutant.className());
        }

        private boolean isSubsetRun() {
            return onlyMutant != null || onlyClasses != null;
        }

        private static Set<String> parseClasses(String value) {
            if (value == null || value.isBlank()) {
                return null;
            }
            Set<String> classes = new HashSet<>();
            for (String part : value.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    classes.add(trimmed);
                }
            }
            return classes.isEmpty() ? null : classes;
        }

        private MutationReport reportForSelectedMutants(List<Entry> mutants, List<Entry> previous) {
            Map<Mutant, Entry> known = new HashMap<>();
            for (Entry entry : previous) {
                known.put(entry.mutant(), entry);
            }
            List<Entry> entries = new ArrayList<>();
            for (Entry entry : mutants) {
                if (isSelected(entry.mutant())) {
                    entries.add(entry);
                } else {
                    Entry kept = known.get(entry.mutant());
                    if (kept != null) {
                        entries.add(kept);
                    }
                }
            }
            return MutationReport.of(entries);
        }

        private final class Repetition implements BeforeClassTemplateInvocationCallback,
                AfterClassTemplateInvocationCallback, BeforeEachCallback, AfterEachCallback,
                TestExecutionExceptionHandler, LifecycleMethodExecutionExceptionHandler, InvocationInterceptor {

            private final Mutant mutant;
            private final boolean last;
            private final boolean confirming;

            Repetition(Mutant mutant, boolean last, boolean confirming) {
                this.mutant = mutant;
                this.last = last;
                this.confirming = confirming;
            }

            @Override
            public void beforeClassTemplateInvocation(ExtensionContext context) {
                if (mutant == null) {
                    System.clearProperty(ActiveMutant.PROPERTY);
                } else {
                    System.setProperty(ActiveMutant.PROPERTY, mutant.name());
                }
            }

            @Override
            public void afterClassTemplateInvocation(ExtensionContext context) {
                System.clearProperty(ActiveMutant.PROPERTY);
                if (last) {
                    report();
                } else if (confirming) {
                    Set<String> first = failedWithMutant.get(mutant);
                    Set<String> second = confirmationFailures.get(mutant);
                    for (String test : first) {
                        if (!second.contains(test)) {
                            intermittentFailures.add(test);
                        }
                    }
                    first.retainAll(second);
                } else if (mutant == null) {
                    chooseTheMutantsThatTheTestsReached();
                } else if (confirmKills && !failedWithMutant.get(mutant).isEmpty() && !confirmed.contains(mutant)) {
                    confirmationFailures.put(mutant, ConcurrentHashMap.newKeySet());
                    toConfirm.add(mutant);
                }
            }

            @Override
            public void beforeEach(ExtensionContext context) {
                System.setProperty(MutantCoverage.CURRENT_TEST_NAME_PROPERTY, TestName.of(context.getUniqueId()));
            }

            @Override
            public void afterEach(ExtensionContext context) {
                System.clearProperty(MutantCoverage.CURRENT_TEST_NAME_PROPERTY);
            }

            @Override
            public void handleTestExecutionException(ExtensionContext context, Throwable throwable) throws Throwable {
                failed(context, throwable);
            }

            /**
             * JUnit does not call a {@link TestExecutionExceptionHandler} for a dynamic test.
             */
            @Override
            public void interceptDynamicTest(Invocation<Void> invocation,
                    DynamicTestInvocationContext invocationContext, ExtensionContext context) throws Throwable {
                try {
                    invocation.proceed();
                } catch (Throwable throwable) {
                    failed(context, throwable);
                }
            }

            @Override
            public void handleBeforeAllMethodExecutionException(ExtensionContext context, Throwable throwable)
                    throws Throwable {
                failed(context, throwable);
            }

            @Override
            public void handleBeforeEachMethodExecutionException(ExtensionContext context, Throwable throwable)
                    throws Throwable {
                failed(context, throwable);
            }

            @Override
            public void handleAfterEachMethodExecutionException(ExtensionContext context, Throwable throwable)
                    throws Throwable {
                failed(context, throwable);
            }

            @Override
            public void handleAfterAllMethodExecutionException(ExtensionContext context, Throwable throwable)
                    throws Throwable {
                failed(context, throwable);
            }

            /**
             * Only the first repetition is the run of the tests that the build is about, so only there a
             * failure is reported to JUnit.
             */
            private void failed(ExtensionContext context, Throwable throwable) throws Throwable {
                if (throwable instanceof TestAbortedException) {
                    throw throwable;
                }
                String test = TestName.of(context.getUniqueId());
                if (mutant != null) {
                    (confirming ? confirmationFailures : failedWithMutant).get(mutant).add(test);
                    return;
                }
                if (last) {
                    failedAfterTheMutants.add(test);
                    return;
                }
                failedBeforeTheMutants.add(test);
                throw throwable;
            }
        }

        private static long runStarted() {
            synchronized (MutantInvocations.class) {
                String started = System.getProperty(RUN_STARTED_PROPERTY);
                if (started != null) {
                    return Long.parseLong(started);
                }
                long now = System.nanoTime();
                System.setProperty(RUN_STARTED_PROPERTY, Long.toString(now));
                return now;
            }
        }

        private static List<Entry> mutantsOfTheApplication(Class<?> testClass) {
            InputStream resource = testClass.getClassLoader().getResourceAsStream(MutationReport.MUTANTS_RESOURCE);
            if (resource == null) {
                resource = Thread.currentThread().getContextClassLoader()
                        .getResourceAsStream(MutationReport.MUTANTS_RESOURCE);
            }
            if (resource == null) {
                throw new IllegalStateException("The list of mutants of the application was not found for "
                        + testClass.getName() + ", although quarkus.mutation-testing.enabled is set");
            }
            try (InputStream in = resource) {
                return MutationReport.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
            } catch (IOException e) {
                throw new UncheckedIOException("Could not read the list of mutants of the application", e);
            }
        }

        /**
         * The file that {@link MutantCoverage} writes to. Unless one is already named, it is a file next
         * to the report, started again with every run of the tests.
         */
        private static Path coverageFile(Path reportFile) {
            String named = System.getProperty(MutantCoverage.FILE_PROPERTY,
                    System.getenv(MutantCoverage.FILE_ENVIRONMENT_VARIABLE));
            if (named != null) {
                return Path.of(named);
            }
            Path file = coverageNextTo(reportFile);
            try {
                Files.createDirectories(file.toAbsolutePath().getParent());
                Files.deleteIfExists(file);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not start the coverage of the mutants in " + file, e);
            }
            System.setProperty(MutantCoverage.FILE_PROPERTY, file.toString());
            return file;
        }

        private static List<String> readLines(Path file) {
            if (!Files.exists(file)) {
                return List.of();
            }
            try {
                return Files.readAllLines(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not read " + file, e);
            }
        }

        private static List<Entry> read(Path file) {
            try {
                return MutationReport.read(file);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not read the mutation report in " + file, e);
            }
        }
    }
}
