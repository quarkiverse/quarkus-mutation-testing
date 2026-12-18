
package io.quarkiverse.mutationtesting.runtime;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * The annotation mutant that is switched on in the running application, if any.
 * <p>
 * It is kept in a system property, written as
 * {@code <fully qualified class>#<method>:<fully qualified annotation>} for an annotation of a method and with
 * {@code @<parameter index>} at the end for an annotation of a parameter, so that the code that runs the
 * tests can switch a mutant on and off without sharing a class loader with the application. An environment
 * variable does the same for a whole run of the tests, when the mutant stays on from start to end.
 */
public final class ActiveMutant {

    public static final String PROPERTY = "io.quarkiverse.mutationtesting.active-mutant";

    public static final String ENVIRONMENT_VARIABLE = "QUARKUS_MUTATION_TESTING_ACTIVE_MUTANT";

    public static final int ON_METHOD = -1;

    public static final int ON_CLASS = -2;

    public static final int ON_FIELD = -3;

    public static final int ON_CONFIG = -4;

    public static final int ON_METHOD_BODY = -5;

    private static final String FIELD_SUFFIX = "@field";

    private ActiveMutant() {
    }

    /**
     * The active mutant, or {@code null} when none is switched on.
     */
    public static String current() {
        return System.getProperty(PROPERTY, System.getenv(ENVIRONMENT_VARIABLE));
    }

    /**
     * Whether the active mutant removes one of the given annotations from the given method.
     */
    public static boolean isAnyOf(String className, String methodName, Set<String> annotationNames) {
        return isAnyOf(className, methodName, null, annotationNames);
    }

    /**
     * @param parameterTypes the type names of the running method, or null when they are not known
     */
    public static boolean isAnyOf(String className, String methodName, List<String> parameterTypes,
            Set<String> annotationNames) {
        String removed = annotationRemovedFrom(className, methodName, parameterTypes, ON_METHOD);
        return removed != null && annotationNames.contains(removed);
    }

    /**
     * Whether the active mutant removes one of the given annotations from the given class.
     */
    public static boolean isAnyOfClass(String className, Set<String> annotationNames) {
        String removed = annotationRemovedFromClass(className);
        return removed != null && annotationNames.contains(removed);
    }

    /**
     * The annotation that the active mutant removes from the given class, or {@code null} when the active
     * mutant is about something else.
     */
    public static String annotationRemovedFromClass(String className) {
        String active = current();
        if (active == null) {
            return null;
        }
        String prefix = className + ":";
        if (!active.startsWith(prefix)) {
            return null;
        }
        String annotation = active.substring(prefix.length());
        return annotation.indexOf('@') < 0 ? annotation : null;
    }

    /**
     * The annotation that the active mutant removes from the given field, or {@code null} when the active
     * mutant is about something else.
     */
    public static String annotationRemovedFromField(String className, String fieldName) {
        String active = current();
        if (active == null || !active.endsWith(FIELD_SUFFIX)) {
            return null;
        }
        String prefix = className + "#" + fieldName + ":";
        if (!active.startsWith(prefix)) {
            return null;
        }
        return active.substring(prefix.length(), active.length() - FIELD_SUFFIX.length());
    }

    static FieldMutant fieldMutant() {
        String active = current();
        if (active == null || !active.endsWith(FIELD_SUFFIX)) {
            return null;
        }
        int hash = active.indexOf('#');
        int colon = active.indexOf(':', hash + 1);
        int suffixStart = active.length() - FIELD_SUFFIX.length();
        if (hash < 0 || colon < 0 || colon >= suffixStart) {
            return null;
        }
        return new FieldMutant(active.substring(0, hash), active.substring(hash + 1, colon),
                active.substring(colon + 1, suffixStart));
    }

    /**
     * When the active mutant removes a configuration entry under {@code prefix}, returns the entry name
     * (between {@code prefix + "."} and {@code ":"}), or {@code null} otherwise.
     */
    public static String configMutant(String prefix) {
        String active = current();
        if (active == null || prefix == null) {
            return null;
        }
        String dotted = prefix + ".";
        if (!active.startsWith(dotted)) {
            return null;
        }
        int colon = active.indexOf(':', dotted.length());
        return colon > dotted.length() ? active.substring(dotted.length(), colon) : null;
    }

    record FieldMutant(String className, String fieldName, String annotation) {
    }

    /**
     * The type names of the parameters of a method, in the form used in the name of a mutant. It is the
     * form of {@code Class.getName()} that Quarkus also uses in {@code MethodDescription}, for example
     * {@code java.lang.String}, {@code int} and {@code [Ljava.lang.String;}.
     */
    public static List<String> parameterTypesOf(Method method) {
        return Arrays.stream(method.getParameterTypes()).map(Class::getName).toList();
    }

    /**
     * The annotation that the active mutant removes from the given method, or from one of its parameters,
     * or {@code null} when the active mutant is about something else.
     *
     * @param parameterIndex the index of the parameter, or {@link #ON_METHOD} for the method itself
     */
    public static String annotationRemovedFrom(String className, String methodName, int parameterIndex) {
        return annotationRemovedFrom(className, methodName, null, parameterIndex);
    }

    /**
     * @param parameterTypes the type names of the running method, or null when they are not known
     */
    public static String annotationRemovedFrom(String className, String methodName,
            List<String> parameterTypes, int parameterIndex) {
        String active = current();
        if (active == null) {
            return null;
        }

        String annotation = annotationPart(active, className, methodName, parameterTypes);
        if (annotation == null) {
            return null;
        }

        int at = annotation.lastIndexOf('@');
        if (parameterIndex == ON_METHOD || parameterIndex == ON_METHOD_BODY) {
            return at < 0 ? annotation : null;
        }

        return at >= 0 && annotation.substring(at + 1).equals(String.valueOf(parameterIndex))
                ? annotation.substring(0, at)
                : null;
    }

    /**
     * The text after "class#method:" or "class#method(types):", or null if the active mutant
     * is about another method.
     */
    private static String annotationPart(String active, String className, String methodName,
            List<String> parameterTypes) {
        String start = className + "#" + methodName;
        if (!active.startsWith(start)) {
            return null;
        }

        String rest = active.substring(start.length());

        if (rest.startsWith(":")) {
            return rest.substring(1);
        }

        if (!rest.startsWith("(") || parameterTypes == null) {
            return null;
        }

        int close = rest.indexOf("):");
        if (close < 0) {
            return null;
        }

        String wanted = rest.substring(1, close);
        return wanted.equals(String.join(",", parameterTypes)) ? rest.substring(close + 2) : null;
    }
}
