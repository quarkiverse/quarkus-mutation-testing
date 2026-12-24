package io.quarkiverse.mutationtesting.runtime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records which test classes reach the methods whose annotation mutants can be switched at run time, so
 * that a mutant is only tried with the tests that can notice it.
 * <p>
 * A line is written once. When the file is gone, because another run of the tests started in the same
 * JVM, as in continuous testing, everything is written again.
 * <p>
 * Nothing is recorded unless a file is named, by the system property or by the environment variable, and
 * a test is running. The running test class is kept in a system property, because the code that runs
 * the tests does not share a class loader with the application. Every line of the file is a test class
 * and {@code <class>#<method>}, separated by a tab, and then the name of the test when it is known.
 * When the types of the parameters are known, a second line names the method with them, as
 * {@code <class>#<method>(<types>)}, so that the tests of each overload can be told apart.
 */
public final class MutantCoverage {

    public static final String FILE_PROPERTY = "io.quarkiverse.mutationtesting.coverage-file";

    public static final String FILE_ENVIRONMENT_VARIABLE = "QUARKUS_MUTATION_TESTING_COVERAGE_FILE";

    public static final String CURRENT_TEST_PROPERTY = "io.quarkiverse.mutationtesting.current-test";

    /**
     * The name of the running test, when the tests are repeated for the mutants.
     */
    public static final String CURRENT_TEST_NAME_PROPERTY = "io.quarkiverse.mutationtesting.current-test-name";

    public static final String TX_ACTIVITY_FILE_PROPERTY = "io.quarkiverse.mutationtesting.tx-activity-file";

    static final String TRANSACTION_WORK_PREFIX = "#tx-work";

    static final String TRANSACTION_OBSERVED_PREFIX = "#tx-observed";

    private static final Set<String> RECORDED = ConcurrentHashMap.newKeySet();

    private MutantCoverage() {
    }

    static void reached(String className, String methodName) {
        reached(className, methodName, null);
    }

    /**
     * @param parameterTypes the type names of the running method, or null when they are not known
     */
    static void reached(String className, String methodName, List<String> parameterTypes) {
        String method = className + "#" + methodName;
        recordTarget(method);
        if (parameterTypes != null) {
            recordTarget(method + "(" + String.join(",", parameterTypes) + ")");
        }
    }

    static void reachedClass(String className) {
        recordTarget(className);
    }

    static void reachedField(String className, String fieldName) {
        recordTarget(className + "#" + fieldName + "@field");
    }

    static boolean isRecordingTransactionActivity() {
        return System.getProperty(TX_ACTIVITY_FILE_PROPERTY) != null;
    }

    static void recordedTransactionWork(String className, String methodName, List<String> parameterTypes) {
        recordPrefixedMethod(TRANSACTION_WORK_PREFIX, className, methodName, parameterTypes);
    }

    static void recordedClassTransactionWork(String className) {
        recordPrefixed(TRANSACTION_WORK_PREFIX, className);
    }

    static void recordedTransactionObserved(String className, String methodName, List<String> parameterTypes) {
        recordPrefixedMethod(TRANSACTION_OBSERVED_PREFIX, className, methodName, parameterTypes);
    }

    static void recordedClassTransactionObserved(String className) {
        recordPrefixed(TRANSACTION_OBSERVED_PREFIX, className);
    }

    public static Set<String> transactionWorkTargets(List<String> lines) {
        return prefixedTargets(TRANSACTION_WORK_PREFIX, lines);
    }

    public static Set<String> transactionObservedTargets(List<String> lines) {
        return prefixedTargets(TRANSACTION_OBSERVED_PREFIX, lines);
    }

    private static Set<String> prefixedTargets(String prefix, List<String> lines) {
        Set<String> targets = new LinkedHashSet<>();
        for (String line : lines) {
            String[] columns = line.split("\t", 3);
            if (columns.length >= 2 && prefix.equals(columns[0])) {
                targets.add(columns[1]);
            }
        }
        return targets;
    }

    private static void recordPrefixedMethod(String prefix, String className, String methodName,
            List<String> parameterTypes) {
        String method = className + "#" + methodName;
        recordPrefixed(prefix, method);
        if (parameterTypes != null) {
            recordPrefixed(prefix, method + "(" + String.join(",", parameterTypes) + ")");
        }
    }

    private static void recordPrefixed(String prefix, String target) {
        String file = System.getProperty(TX_ACTIVITY_FILE_PROPERTY);
        if (file == null) {
            return;
        }
        Path path = Path.of(file);
        if (!Files.exists(path)) {
            RECORDED.clear();
        }
        String line = prefix + "\t" + target;
        if (RECORDED.add(file + "\t" + line)) {
            append(path, line);
        }
    }

    static boolean isRecording() {
        return coverageFile() != null;
    }

    static void reachedConfig(String key) {
        recordTarget(key);
    }

    private static String coverageFile() {
        return System.getProperty(FILE_PROPERTY, System.getenv(FILE_ENVIRONMENT_VARIABLE));
    }

    private static void recordTarget(String target) {
        String file = coverageFile();
        if (file == null) {
            return;
        }
        String test = System.getProperty(CURRENT_TEST_PROPERTY);
        if (test == null) {
            return;
        }
        Path path = Path.of(file);
        if (!Files.exists(path)) {
            RECORDED.clear();
        }
        String name = System.getProperty(CURRENT_TEST_NAME_PROPERTY);
        record(file, path, test, target, name);
    }

    private static void record(String file, Path path, String test, String method, String name) {
        String line = test + "\t" + method + (name == null ? "" : "\t" + name);
        if (RECORDED.add(file + "\t" + line)) {
            append(path, line);
        }
    }

    private static synchronized void append(Path file, String line) {
        try {
            Files.writeString(file, line + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not record mutant coverage in " + file, e);
        }
    }
}
