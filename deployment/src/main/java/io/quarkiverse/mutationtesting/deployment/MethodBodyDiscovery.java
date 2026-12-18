package io.quarkiverse.mutationtesting.deployment;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.PrimitiveType;
import org.jboss.jandex.Type;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.Switchability;
import io.quarkus.arc.processor.BeanInfo;

/**
 * Finds CDI bean business methods whose bodies can be replaced with fixed return values when
 * {@code quarkus.mutation-testing.mutators.method-body} is enabled.
 */
final class MethodBodyDiscovery {

    private static final int BRIDGE_FLAG = 0x00000040;

    private static final Set<String> OBJECT_METHODS = Set.of("equals", "hashCode", "toString", "clone", "finalize");

    private static final Set<DotName> ZERO_BOXED_TYPES = Set.of(
            DotNames.JAVA_LANG_BYTE,
            DotNames.JAVA_LANG_SHORT,
            DotNames.JAVA_LANG_INTEGER,
            DotNames.JAVA_LANG_LONG,
            DotNames.JAVA_LANG_FLOAT,
            DotNames.JAVA_LANG_DOUBLE,
            DotNames.JAVA_LANG_CHARACTER);

    private static final Set<DotName> EMPTY_TYPES = Set.of(
            DotNames.JAVA_UTIL_OPTIONAL,
            DotNames.JAVA_UTIL_OPTIONAL_INT,
            DotNames.JAVA_UTIL_OPTIONAL_LONG,
            DotNames.JAVA_UTIL_OPTIONAL_DOUBLE,
            DotNames.JAVA_UTIL_LIST,
            DotNames.JAVA_UTIL_SET,
            DotNames.JAVA_UTIL_MAP,
            DotNames.JAVA_UTIL_COLLECTION,
            DotNames.JAVA_LANG_ITERABLE,
            DotNames.JAVA_UTIL_STREAM,
            DotNames.MUTINY_MULTI);

    private MethodBodyDiscovery() {
    }

    static boolean isEligibleBeanClass(ClassInfo clazz) {
        int flags = clazz.flags();
        return !Modifier.isFinal(flags)
                && !Modifier.isAbstract(flags)
                && !Modifier.isInterface(flags)
                && !clazz.isEnum()
                && !clazz.isRecord()
                && !clazz.isAnnotation()
                && !clazz.isSynthetic()
                && !clazz.hasDeclaredAnnotation(DotNames.INTERCEPTOR);
    }

    static boolean isEligibleMethod(MethodInfo method) {
        String name = method.name();
        if ("<init>".equals(name) || "<clinit>".equals(name) || OBJECT_METHODS.contains(name)) {
            return false;
        }
        short flags = method.flags();
        return !Modifier.isPrivate(flags)
                && !Modifier.isStatic(flags)
                && !Modifier.isFinal(flags)
                && !Modifier.isAbstract(flags)
                && !Modifier.isNative(flags)
                && !method.isSynthetic()
                && (flags & BRIDGE_FLAG) == 0;
    }

    static String replacementLabel(Type returnType) {
        if (returnType.kind() == Type.Kind.VOID || DotNames.JAVA_LANG_VOID.equals(returnType.name())) {
            return "method-body(void)";
        }
        if (returnType.kind() == Type.Kind.PRIMITIVE) {
            return returnType.asPrimitiveType().primitive() == PrimitiveType.Primitive.BOOLEAN
                    ? "method-body(false)"
                    : "method-body(0)";
        }
        DotName name = returnType.name();
        if (DotNames.JAVA_LANG_BOOLEAN.equals(name)) {
            return "method-body(false)";
        }
        if (ZERO_BOXED_TYPES.contains(name)) {
            return "method-body(0)";
        }
        if (EMPTY_TYPES.contains(name)) {
            return "method-body(empty)";
        }
        return "method-body(null)";
    }

    static Map<Mutant, Switchability> mutants(IndexView rootIndex, Collection<BeanInfo> beans,
            MutantSelection selection) {
        if (!selection.methodBody()) {
            return Map.of();
        }
        Set<Mutant> discovered = new LinkedHashSet<>();
        for (BeanInfo bean : beans) {
            if (!bean.isClassBean() || bean.isInterceptor() || bean.getBeanClass() == null) {
                continue;
            }
            DotName beanClassDotName = bean.getBeanClass();
            ClassInfo beanClass = rootIndex.getClassByName(beanClassDotName);
            if (beanClass == null || !isEligibleBeanClass(beanClass)
                    || MutantDiscovery.isPartOfATestClass(rootIndex, beanClass)
                    || !selection.selects(beanClassDotName.toString())) {
                continue;
            }
            String className = beanClass.name().toString();
            for (MethodInfo method : beanClass.methods()) {
                if (!isEligibleMethod(method)) {
                    continue;
                }
                discovered.add(new Mutant(className, method.name(), method.descriptor(),
                        replacementLabel(method.returnType()), ActiveMutant.ON_METHOD_BODY));
            }
        }
        List<Mutant> sorted = new ArrayList<>(discovered);
        sorted.sort(MutantDiscovery.STABLE_ORDER);
        Map<Mutant, Switchability> mutants = new LinkedHashMap<>();
        for (Mutant mutant : sorted) {
            mutants.put(mutant, Switchability.SWITCHABLE);
        }
        return mutants;
    }
}
