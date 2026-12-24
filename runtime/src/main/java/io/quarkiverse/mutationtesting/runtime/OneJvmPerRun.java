package io.quarkiverse.mutationtesting.runtime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Stops a run of the tests that the build tool spread over several JVMs. What the test classes found is
 * carried from one to the next by system properties, so each JVM would start the report again.
 * <p>
 * Every JVM leaves a file next to the report, named after its process and the one that started it. Another
 * living JVM with the same origin belongs to the same run. A JVM that is over may be from an earlier run or
 * from another execution of the same build, so JVMs that run one after the other are not noticed.
 */
final class OneJvmPerRun {

    /**
     * Followed by the report, names the test classes of the test plans that are over, when this JVM was
     * started by Surefire. With one JVM, Surefire puts every test class in the first plan, and a later one
     * only repeats the tests that failed.
     */
    static final String FINISHED_CLASSES_PREFIX = "io.quarkiverse.mutationtesting.finished-classes.";

    static final String PLAN_CLASSES_PREFIX = "io.quarkiverse.mutationtesting.plan-classes.";

    static final String DIRECTORY = "running";

    private static final String MESSAGE = "Mutation testing needs all the test classes in one JVM, but the build runs"
            + " them in more than one, so the report would be wrong and was not written. In Maven Surefire use"
            + " forkCount=1 and reuseForks=true, in Gradle maxParallelForks=1 and forkEvery=0.";

    private static final long START_TOLERANCE_MILLIS = 10_000;

    private OneJvmPerRun() {
    }

    /**
     * Has to be called before a test class changes the files of the run.
     */
    static void joinedBy(String testClass, Path reportFile) {
        Set<String> finished = classesIn(FINISHED_CLASSES_PREFIX + reportFile);
        if (!finished.isEmpty() && !finished.contains(testClass)) {
            refuse(reportFile);
        }
        add(PLAN_CLASSES_PREFIX + reportFile, Set.of(testClass));
        check(reportFile);
    }

    /**
     * Has to be called after the report is written as well, because another JVM may have joined since the
     * test class started.
     */
    static void check(Path reportFile) {
        Claim own = Claim.ofThisJvm();
        Path directory = reportFile.resolveSibling(DIRECTORY);
        Path ownFile = directory.resolve(own.fileName());
        try {
            Files.createDirectories(directory);
            if (Files.notExists(ownFile)) {
                Files.createFile(ownFile);
                ownFile.toFile().deleteOnExit();
            }
            boolean shared = Files.size(ownFile) > 0;
            for (Path file : claimsIn(directory)) {
                Claim claim = Claim.parse(file.getFileName().toString());
                if (claim == null || claim.equals(own)) {
                    continue;
                }
                if (!claim.isAlive()) {
                    Files.deleteIfExists(file);
                } else if (claim.launcher() == own.launcher()) {
                    shared = true;
                    tell(file);
                }
            }
            if (shared) {
                refuse(reportFile);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not check which JVMs run the tests in " + directory, e);
        }
    }

    static void planFinished() {
        for (String property : System.getProperties().stringPropertyNames()) {
            if (!property.startsWith(PLAN_CLASSES_PREFIX)) {
                continue;
            }
            Set<String> classes = classesIn(property);
            System.clearProperty(property);
            if (isForkOfSurefire()) {
                add(FINISHED_CLASSES_PREFIX + property.substring(PLAN_CLASSES_PREFIX.length()), classes);
            }
        }
    }

    /**
     * The other JVM may not start a test class any more while this one is alive, so it is told in its file.
     */
    private static void tell(Path claimOfTheOther) throws IOException {
        try {
            Files.writeString(claimOfTheOther, "shared", StandardOpenOption.WRITE);
        } catch (NoSuchFileException e) {
            return;
        }
    }

    private static void refuse(Path reportFile) {
        try {
            Files.deleteIfExists(reportFile);
            Files.deleteIfExists(reportFile.resolveSibling(PitXmlReport.FILE));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not remove the mutation report in " + reportFile, e);
        }
        throw new IllegalStateException(MESSAGE);
    }

    private static List<Path> claimsIn(Path directory) throws IOException {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            stream.forEach(files::add);
        }
        return files;
    }

    private static boolean isForkOfSurefire() {
        String command = System.getProperty("sun.java.command", "");
        return command.contains("surefirebooter") || command.contains("surefire.booter.ForkedBooter");
    }

    private static Set<String> classesIn(String property) {
        String classes = System.getProperty(property);
        return classes == null ? Set.of() : Set.of(classes.split(","));
    }

    private static void add(String property, Set<String> classes) {
        Set<String> all = new TreeSet<>(classesIn(property));
        all.addAll(classes);
        System.setProperty(property, String.join(",", all));
    }

    private record Claim(long pid, long startedMillis, long launcher) {

        static Claim ofThisJvm() {
            ProcessHandle process = ProcessHandle.current();
            return new Claim(process.pid(), startOf(process), launcherOf(process));
        }

        static Claim parse(String fileName) {
            String[] parts = fileName.split("-");
            try {
                return parts.length != 3 ? null
                        : new Claim(Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]));
            } catch (NumberFormatException e) {
                return null;
            }
        }

        String fileName() {
            return pid + "-" + startedMillis + "-" + launcher;
        }

        /**
         * The number of a process that is over can be given to a new one, which then started at another time.
         */
        boolean isAlive() {
            return ProcessHandle.of(pid)
                    .filter(ProcessHandle::isAlive)
                    .filter(process -> Math.abs(startOf(process) - startedMillis) < START_TOLERANCE_MILLIS)
                    .isPresent();
        }

        private static long startOf(ProcessHandle process) {
            return process.info().startInstant().map(Instant::toEpochMilli).orElse(0L);
        }

        /**
         * The JVM of the build tool. A shell can be in between, and is another one for every JVM.
         */
        private static long launcherOf(ProcessHandle process) {
            Optional<ProcessHandle> parent = process.parent();
            for (Optional<ProcessHandle> next = parent; next.isPresent(); next = next.get().parent()) {
                if (next.get().info().command().filter(Claim::isJava).isPresent()) {
                    return next.get().pid();
                }
            }
            return parent.map(ProcessHandle::pid).orElse(0L);
        }

        private static boolean isJava(String command) {
            Path executable = Path.of(command).getFileName();
            return executable != null && executable.toString().startsWith("java");
        }
    }
}
