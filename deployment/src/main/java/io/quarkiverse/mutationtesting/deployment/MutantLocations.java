package io.quarkiverse.mutationtesting.deployment;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.quarkiverse.mutationtesting.deployment.MutantSources.MethodSource;
import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.TypeArguments;

/**
 * Where the mutants are in the text of the sources, for a report that shows them in place.
 * <p>
 * A class file only has the lines of the body of a method, so the annotation is looked for in the source,
 * upwards from the first line of the body. When it is not found there, as for an interceptor binding that a
 * stereotype brings, the mutant is shown on the line that declares the method, the field or the class.
 */
final class MutantLocations {

    private static final String CONFIGURATION = "application.properties";

    private static final int LINES_OF_A_DECLARATION = 30;

    private static final Pattern STRING = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"");

    // On a one-line declaration the parameter list is followed by the body, possibly after
    // a throws clause in Java or a return type in Kotlin.
    private static final Pattern METHOD_BODY = Pattern.compile("\\)\\s*(?:throws\\b|:|\\{|=)");

    /**
     * From the first character to the one after the last, both counted from 1.
     */
    record Span(int startLine, int startColumn, int endLine, int endColumn) {
    }

    private MutantLocations() {
    }

    /**
     * The lines of {@link io.quarkiverse.mutationtesting.runtime.ElementsReport#LOCATIONS_FILE}. A mutant
     * whose source is not found has no path to read it from, and the report makes up a line for it.
     *
     * @param projectDirectory the directory of the module that has the tests, the paths of the report start
     *        from it
     * @param sourceDirectories where the sources and the resources of the mutated modules are
     */
    static List<String> lines(Collection<Mutant> mutants, Function<String, byte[]> classFile, Path projectDirectory,
            Collection<Path> sourceDirectories) {
        Map<Path, List<String>> sources = new HashMap<>();
        List<String> lines = new ArrayList<>();
        for (Mutant mutant : mutants) {
            boolean onConfig = mutant.parameterIndex() == ActiveMutant.ON_CONFIG;
            MethodSource method = onConfig ? null : MutantSources.locate(mutant, classFile);
            String relative = onConfig ? CONFIGURATION : packagePath(mutant.className()) + method.sourceFile();
            Path file = find(sourceDirectories, relative);
            List<String> source = file == null ? null : sources.computeIfAbsent(file, MutantLocations::read);
            Span span = source == null || source.isEmpty() ? null
                    : onConfig ? ofConfiguration(source, mutant) : of(source, mutant, method.line());
            if (span == null) {
                lines.add(String.join("\t", mutant.name(), relative, "", "1", "1", "1", "1"));
            } else {
                lines.add(String.join("\t", mutant.name(), pathFrom(projectDirectory, file), file.toString(),
                        Integer.toString(span.startLine()), Integer.toString(span.startColumn()),
                        Integer.toString(span.endLine()), Integer.toString(span.endColumn())));
            }
        }
        return lines;
    }

    /**
     * @param firstBodyLine the first line of the body of the method, which is all that the class file knows
     */
    static Span of(List<String> source, Mutant mutant, int firstBodyLine) {
        int index = mutant.parameterIndex();
        int declaration;
        int searchFrom;
        if (index == ActiveMutant.ON_CLASS) {
            declaration = declarationOfTheClass(source, mutant.className());
            searchFrom = declaration;
        } else if (index == ActiveMutant.ON_FIELD) {
            declaration = declarationOfTheField(source, mutant);
            searchFrom = declaration;
        } else {
            searchFrom = Math.max(1, Math.min(firstBodyLine, source.size()));
            declaration = declarationOfTheMethod(source, mutant.methodName(), searchFrom);
        }
        if (index != ActiveMutant.ON_METHOD_BODY) {
            Span annotation = annotation(source, mutant, declaration, searchFrom);
            if (annotation != null) {
                return annotation;
            }
        }
        String line = source.get(declaration - 1);
        int start = line.length() - line.stripLeading().length();
        return new Span(declaration, start + 1, declaration, Math.max(start + 1, line.stripTrailing().length()) + 1);
    }

    /**
     * The line of the policy of the permission, whatever the profile, or {@code null} when the permission
     * comes from somewhere else.
     */
    static Span ofConfiguration(List<String> source, Mutant mutant) {
        Pattern key = Pattern
                .compile("^\\s*(%[\\w,-]+\\.)?" + Pattern.quote(mutant.className() + "." + mutant.methodName()) + "\\.");
        int found = 0;
        for (int line = 1; line <= source.size(); line++) {
            String text = source.get(line - 1);
            if (key.matcher(text).find() && (found == 0 || text.contains(".policy"))) {
                found = line;
                if (text.contains(".policy")) {
                    break;
                }
            }
        }
        if (found == 0) {
            return null;
        }
        String text = source.get(found - 1);
        int start = text.length() - text.stripLeading().length();
        return new Span(found, start + 1, found, text.stripTrailing().length() + 1);
    }

    private static Span annotation(List<String> source, Mutant mutant, int declaration, int searchFrom) {
        Pattern use = Pattern.compile("@(?:[\\w.]+\\.)?" + Pattern.quote(nameInTheSource(mutant.annotation())) + "\\b");
        boolean ofParameter = mutant.parameterIndex() >= 0;
        boolean onATypeArgument = !TypeArguments.indexesOf(mutant.annotation()).isEmpty();
        if (ofParameter) {
            Matcher name = Pattern.compile("\\b" + Pattern.quote(mutant.methodName()) + "\\s*\\(")
                    .matcher(source.get(declaration - 1));
            int after = name.find() ? name.end() : 0;
            for (int line = declaration; line <= searchFrom; line++) {
                Matcher matcher = use.matcher(source.get(line - 1));
                if (find(matcher, source.get(line - 1), line == declaration ? after : 0, onATypeArgument)) {
                    return ending(source, line, matcher.start(), matcher.end());
                }
            }
            return null;
        }
        for (int line = declaration; line >= 1 && line > declaration - LINES_OF_A_DECLARATION; line--) {
            String text = source.get(line - 1);
            String trimmed = text.strip();
            if (line < declaration && !trimmed.startsWith("@")
                    && (trimmed.endsWith("}") || trimmed.endsWith(";") || trimmed.endsWith("{"))) {
                return null;
            }
            Matcher matcher = use.matcher(text);
            if (find(matcher, text, 0, onATypeArgument)) {
                return ending(source, line, matcher.start(), matcher.end());
            }
        }
        return null;
    }

    /**
     * An annotation on a type argument is between the angle brackets of a type, and the one on the element
     * itself is before the type. A line that has only one of the two has the one of the element.
     */
    private static boolean find(Matcher use, String text, int from, boolean onATypeArgument) {
        boolean found = use.find(from);
        while (found && isBetweenAngleBrackets(text, use.start()) != onATypeArgument) {
            found = use.find();
        }
        return found || !onATypeArgument && use.find(from);
    }

    private static boolean isBetweenAngleBrackets(String text, int column) {
        int open = 0;
        for (int at = 0; at < column; at++) {
            if (text.charAt(at) == '<') {
                open++;
            } else if (text.charAt(at) == '>' && open > 0) {
                open--;
            }
        }
        return open > 0;
    }

    /**
     * An annotation ends after its name, or after the parenthesis that closes its values, which can be some
     * lines further on.
     */
    private static Span ending(List<String> source, int line, int start, int nameEnd) {
        String text = source.get(line - 1);
        int next = nameEnd;
        while (next < text.length() && Character.isWhitespace(text.charAt(next))) {
            next++;
        }
        if (next == text.length() || text.charAt(next) != '(') {
            return new Span(line, start + 1, line, nameEnd + 1);
        }
        int open = 0;
        for (int at = line; at <= source.size() && at < line + LINES_OF_A_DECLARATION; at++) {
            String current = source.get(at - 1);
            for (int column = at == line ? next : 0; column < current.length(); column++) {
                char character = current.charAt(column);
                if (character == '(') {
                    open++;
                } else if (character == ')' && --open == 0) {
                    return new Span(line, start + 1, at, column + 2);
                }
            }
        }
        return new Span(line, start + 1, line, nameEnd + 1);
    }

    /**
     * A repeated annotation is written as the one that it holds, and a nested one with or without the class
     * around it.
     */
    private static String nameInTheSource(String mutated) {
        String annotation = TypeArguments.annotationOf(mutated);
        String name = ActiveMutant.ANY_USER_FOR_ROLES.equals(annotation) ? "RolesAllowed"
                : annotation.endsWith("$List") ? annotation.substring(0, annotation.length() - "$List".length())
                        : annotation;
        return name.substring(Math.max(name.lastIndexOf('.'), name.lastIndexOf('$')) + 1);
    }

    private static int declarationOfTheClass(List<String> source, String className) {
        String simpleName = className.substring(Math.max(className.lastIndexOf('.'), className.lastIndexOf('$')) + 1);
        return firstLineWith(source,
                "\\b(class|interface|record|enum|object)\\s+" + Pattern.quote(simpleName) + "\\b", 1);
    }

    /**
     * The name of a field comes after its type, or after {@code val} or {@code var} in Kotlin. The name of a
     * value of an annotation comes after a parenthesis or a comma, or starts the line. A line that has the name
     * in any place is only taken when no line has it after a type, as for a type that ends on the line before.
     */
    private static int declarationOfTheField(List<String> source, Mutant mutant) {
        List<String> code = source.stream().map(line -> STRING.matcher(line).replaceAll("\"\"")).toList();
        String name = "\\b" + Pattern.quote(mutant.methodName()) + "\\b\\s*[;=:]";
        return firstLineWith(code, "[\\w$>\\]]\\s+" + name,
                firstLineWith(code, name, declarationOfTheClass(source, mutant.className())));
    }

    private static int declarationOfTheMethod(List<String> source, String methodName, int firstBodyLine) {
        Pattern name = Pattern.compile("\\b" + Pattern.quote(methodName) + "\\s*\\(");
        for (int line = firstBodyLine; line >= 1 && line > firstBodyLine - LINES_OF_A_DECLARATION; line--) {
            String text = source.get(line - 1);
            Matcher match = name.matcher(text);
            // The first statement can be a call to a method of the same name.
            if (match.find() && (line < firstBodyLine || METHOD_BODY.matcher(text).find(match.end()))) {
                return line;
            }
        }
        return firstBodyLine;
    }

    private static int firstLineWith(List<String> source, String regex, int otherwise) {
        Pattern pattern = Pattern.compile(regex);
        for (int line = 1; line <= source.size(); line++) {
            if (pattern.matcher(source.get(line - 1)).find()) {
                return line;
            }
        }
        return otherwise;
    }

    private static Path find(Collection<Path> sourceDirectories, String relative) {
        for (Path directory : sourceDirectories) {
            Path source = directory.resolve(relative);
            if (Files.isRegularFile(source)) {
                return source;
            }
        }
        return null;
    }

    private static List<String> read(Path file) {
        try {
            return List.of(Files.readString(file, StandardCharsets.UTF_8).split("\n", -1));
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    /**
     * The path from the directory of the module that has the tests, or from the first directory above it that
     * also has the source, as for another module of the build.
     */
    private static String pathFrom(Path projectDirectory, Path source) {
        for (Path directory = projectDirectory; directory != null; directory = directory.getParent()) {
            if (source.startsWith(directory) && directory.getNameCount() > 0) {
                return directory.relativize(source).toString().replace(File.separatorChar, '/');
            }
        }
        return source.toString().replace(File.separatorChar, '/');
    }

    private static String packagePath(String className) {
        int lastDot = className.lastIndexOf('.');
        return lastDot < 0 ? "" : className.substring(0, lastDot + 1).replace('.', '/');
    }
}
