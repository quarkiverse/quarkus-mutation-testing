package io.quarkiverse.mutationtesting.runtime;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import io.quarkiverse.mutationtesting.runtime.MutationReport.Entry;
import io.quarkiverse.mutationtesting.runtime.MutationReport.Status;

/**
 * The result of a run in the format of the {@code mutations.xml} file of PIT, which build servers and
 * dashboards already read.
 * <p>
 * What PIT has and an annotation mutant does not is mapped as follows. The line is the first line of the body
 * of the method. The mutator names the kind of annotation. The index tells the mutants of one method apart.
 * The number of tests is the number of tests that reach the method. A mutant that could not be decided or
 * was not run is {@code NOT_STARTED}, and a mutant that cannot be switched is left out.
 */
public final class PitXmlReport {

    public static final String FILE = "mutations.xml";

    private static final Pattern ROOT = Pattern.compile("<mutations\\b([^>]*?)/?>");

    /**
     * The file next to the report with the source file and the line of every mutant, written when the
     * application is built: class, method, descriptor, source file and line, separated by tabs.
     */
    public static final String SOURCES_FILE = "mutant-sources.tsv";

    private PitXmlReport() {
    }

    /**
     * @param sources the lines of {@link #SOURCES_FILE}
     * @param coverage the lines of the coverage file of the run. A line without the name of a test comes
     *        from a test class that was not repeated for the mutants, so its tests ran with none
     */
    public static List<String> lines(List<Entry> entries, List<String> sources, List<String> coverage) {
        Map<String, String[]> sourceOf = new HashMap<>();
        for (String line : sources) {
            String[] columns = line.split("\t", -1);
            if (columns.length == 5) {
                sourceOf.put(columns[0] + '\t' + columns[1] + '\t' + columns[2], columns);
            }
        }
        Map<String, Set<String>> testsReaching = new HashMap<>();
        for (String line : coverage) {
            String[] columns = line.split("\t", 3);
            if (columns.length == 3) {
                testsReaching.computeIfAbsent(columns[1], method -> new HashSet<>()).add(columns[2]);
            }
        }
        Map<String, Integer> mutantsOfMethod = new HashMap<>();
        List<String> lines = new ArrayList<>();
        lines.add("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        lines.add("<mutations>");
        for (Entry entry : entries) {
            Mutant mutant = entry.mutant();
            String method = mutant.className() + '\t' + mutant.methodName() + '\t' + mutant.methodDescriptor();
            int index = mutantsOfMethod.merge(method, 1, Integer::sum) - 1;
            if (entry.status() == Status.NOT_SWITCHED
                    || entry.status() == Status.SUPPRESSED
                    || entry.status() == Status.LIKELY_EQUIVALENT) {
                continue;
            }
            String[] source = sourceOf.get(method);
            boolean killed = entry.status() == Status.KILLED;
            boolean detected = killed || entry.status() == Status.TIMED_OUT;
            int tests = entry.status() == Status.NO_COVERAGE || entry.status() == Status.NOT_RUN ? 0
                    : testsReaching.getOrDefault(mutant.method(), Set.of()).size();
            String sourceFile = mutant.parameterIndex() == ActiveMutant.ON_CONFIG ? "application.properties"
                    : (source == null ? sourceFileOf(mutant.className()) : source[3]);
            lines.add("<mutation detected='" + detected + "' status='" + pitStatus(entry.status())
                    + "' numberOfTestsRun='" + tests + "'>"
                    + element("sourceFile", sourceFile)
                    + element("mutatedClass", mutant.className())
                    + element("mutatedMethod", mutant.methodName())
                    + element("methodDescription", mutant.methodDescriptor())
                    + element("lineNumber", source == null ? "1" : source[4])
                    + element("mutator", mutator(mutant))
                    + "<indexes><index>" + index + "</index></indexes><blocks><block>0</block></blocks>"
                    + (killed ? element("killingTest", entry.detail()) : "<killingTest/>")
                    + element("description", description(mutant))
                    + "</mutation>");
        }
        lines.add("</mutations>");
        return lines;
    }

    private static String pitStatus(Status status) {
        return status == Status.UNDECIDED || status == Status.NOT_RUN ? "NOT_STARTED" : status.name();
    }

    static String mutator(Mutant mutant) {
        if (mutant.parameterIndex() == ActiveMutant.ON_CONFIG) {
            return "RemoveHttpPermissionConfig";
        }
        if (mutant.parameterIndex() == ActiveMutant.ON_METHOD_BODY) {
            return "ReplaceMethodBody";
        }
        String annotation = mutant.annotation();
        if (ActiveMutant.ANY_USER_FOR_ROLES.equals(annotation)) {
            return "ReplaceRolesAllowedWithAuthenticated";
        }
        if (annotation.startsWith("jakarta.transaction.")) {
            return "RemoveTransactionAnnotation";
        }
        if (annotation.startsWith("jakarta.validation.") || isOnAValidatedPlace(mutant) || isConstraint(annotation)) {
            return "RemoveValidationAnnotation";
        }
        if (annotation.startsWith("jakarta.annotation.security.") || annotation.startsWith("io.quarkus.security.")) {
            return "RemoveSecurityAnnotation";
        }
        return "RemoveInterceptorBinding";
    }

    /**
     * Only {@code @Valid} and constraints are mutated on a parameter, a field or a type argument.
     */
    private static boolean isOnAValidatedPlace(Mutant mutant) {
        return mutant.parameterIndex() >= 0 || mutant.parameterIndex() == ActiveMutant.ON_FIELD
                || !TypeArguments.indexesOf(mutant.annotation()).isEmpty();
    }

    /**
     * A constraint on a return value has the place of an interceptor binding, so the annotation itself is asked.
     * The report is written by the JVM of the tests, which has the classes of the application.
     */
    private static boolean isConstraint(String annotation) {
        try {
            Class<?> type = Class.forName(annotation, false, Thread.currentThread().getContextClassLoader());
            return hasConstraint(type) || isContainerOfAConstraint(type);
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /**
     * The container of a repeated constraint can have any name, but its {@code value()} returns the constraints.
     */
    private static boolean isContainerOfAConstraint(Class<?> type) {
        try {
            Class<?> value = type.getDeclaredMethod("value").getReturnType();
            return value.isArray() && hasConstraint(value.getComponentType());
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static boolean hasConstraint(Class<?> type) {
        for (Annotation meta : type.getAnnotations()) {
            if ("jakarta.validation.Constraint".equals(meta.annotationType().getName())) {
                return true;
            }
        }
        return false;
    }

    static String description(Mutant mutant) {
        if (mutant.parameterIndex() == ActiveMutant.ON_CONFIG) {
            return "removed HTTP permission " + mutant.className() + "." + mutant.methodName()
                    + " (policy " + mutant.annotation() + ")";
        }
        if (mutant.parameterIndex() == ActiveMutant.ON_METHOD_BODY) {
            String annotation = mutant.annotation();
            String value = annotation.startsWith("method-body(") && annotation.endsWith(")")
                    ? annotation.substring("method-body(".length(), annotation.length() - 1)
                    : annotation;
            return "void".equals(value) ? "removed body of void method" : "replaced body of method with " + value;
        }
        if (ActiveMutant.ANY_USER_FOR_ROLES.equals(mutant.annotation())) {
            return "replaced @RolesAllowed with @Authenticated on the "
                    + (mutant.parameterIndex() == ActiveMutant.ON_CLASS ? "class" : "method");
        }
        String name = TypeArguments.annotationOf(mutant.annotation());
        String annotation = name.substring(name.lastIndexOf('.') + 1).replace('$', '.');
        List<Integer> typeArguments = TypeArguments.indexesOf(mutant.annotation());
        String from = " from " + (typeArguments.isEmpty() ? ""
                : "type argument " + TypeArguments.of("", typeArguments) + " of ");
        if (mutant.parameterIndex() == ActiveMutant.ON_CLASS) {
            return "removed @" + annotation + " from the class";
        }
        if (mutant.parameterIndex() == ActiveMutant.ON_FIELD) {
            return "removed @" + annotation + from + "field " + mutant.methodName();
        }
        if (mutant.parameterIndex() == ActiveMutant.ON_METHOD) {
            return "removed @" + annotation + from + (typeArguments.isEmpty() ? "the method" : "the return type");
        }
        return "removed @" + annotation + from + "parameter " + mutant.parameterIndex();
    }

    private static String sourceFileOf(String className) {
        String simpleName = className.substring(className.lastIndexOf('.') + 1);
        int nested = simpleName.indexOf('$');
        return (nested < 0 ? simpleName : simpleName.substring(0, nested)) + ".java";
    }

    private static String element(String name, String text) {
        return "<" + name + ">" + text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("'", "&apos;").replace("\"", "&quot;") + "</" + name + ">";
    }

    /**
     * Resolves a PIT {@code mutations.xml} file from a file path, a directory containing {@code mutations.xml},
     * or a directory containing timestamped PIT report subdirectories (picking the most recent one).
     */
    public static Path resolvePitXml(Path path) throws IOException {
        if (path == null || !Files.exists(path)) {
            return null;
        }
        if (Files.isRegularFile(path)) {
            return path;
        }
        if (!Files.isDirectory(path)) {
            return null;
        }
        Path direct = path.resolve(FILE);
        if (Files.isRegularFile(direct)) {
            return direct;
        }
        try (Stream<Path> entries = Files.list(path)) {
            return entries.filter(Files::isDirectory)
                    .map(dir -> dir.resolve(FILE))
                    .filter(Files::isRegularFile)
                    .max(Comparator.comparing(PitXmlReport::lastModifiedTime)
                            .thenComparing(file -> file.getParent().getFileName().toString()))
                    .orElse(null);
        }
    }

    private static FileTime lastModifiedTime(Path file) {
        try {
            return Files.getLastModifiedTime(file);
        } catch (IOException e) {
            return FileTime.fromMillis(0);
        }
    }

    /**
     * Merges a PIT {@code mutations.xml} file (or directory) into this extension's XML report lines, returning
     * {@code ownLines} unchanged when no PIT report exists at {@code pitPath}.
     */
    public static List<String> merge(List<String> ownLines, Path pitPath) throws IOException {
        Path resolved = resolvePitXml(pitPath);
        if (resolved == null) {
            return ownLines;
        }
        return merge(ownLines, Files.readAllLines(resolved, StandardCharsets.UTF_8));
    }

    /**
     * Merges PIT's {@code mutations.xml} lines and this extension's XML report lines into a single valid
     * {@code mutations.xml} document. The root element keeps the attributes that PIT gave it, such as
     * {@code partial="true"}.
     */
    public static List<String> merge(List<String> ownLines, List<String> pitLines) {
        List<String> merged = new ArrayList<>();
        merged.add("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        merged.add("<mutations" + attributesOfTheRoot(pitLines) + ">");
        addMutationElements(pitLines, merged);
        addMutationElements(ownLines, merged);
        merged.add("</mutations>");
        return merged;
    }

    private static String attributesOfTheRoot(List<String> lines) {
        if (lines == null) {
            return "";
        }
        for (String line : lines) {
            Matcher root = ROOT.matcher(line);
            if (root.find()) {
                return root.group(1).stripTrailing();
            }
        }
        return "";
    }

    private static void addMutationElements(List<String> lines, List<String> target) {
        if (lines == null) {
            return;
        }
        for (String line : lines) {
            String stripped = ROOT.matcher(line.replaceFirst("^\\s*<\\?xml[^>]*\\?>\\s*", "")).replaceAll("")
                    .replace("</mutations>", "");
            if (!stripped.isBlank()) {
                target.add(stripped);
            }
        }
    }
}
