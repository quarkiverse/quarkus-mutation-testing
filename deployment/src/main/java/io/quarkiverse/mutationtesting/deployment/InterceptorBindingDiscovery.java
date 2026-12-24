package io.quarkiverse.mutationtesting.deployment;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.Switchability;
import io.quarkus.arc.processor.BeanDeploymentValidator.ValidationContext;
import io.quarkus.arc.processor.BeanInfo;

/**
 * Finds CDI interceptor bindings applied to application bean methods and classes via ArC's resolved
 * bindings, excluding bindings handled by dedicated switches or default observability noise annotations.
 */
final class InterceptorBindingDiscovery {

    private static final Set<DotName> EXCLUDED_BINDINGS = Set.of(
            DotNames.ROLES_ALLOWED,
            DotNames.DENY_ALL,
            DotNames.PERMIT_ALL,
            DotNames.AUTHENTICATED,
            DotNames.PERMISSIONS_ALLOWED,
            DotNames.PERMISSIONS_ALLOWED_LIST,
            DotNames.TRANSACTIONAL,
            DotNames.SWITCHABLE_TRANSACTIONAL,
            DotNames.SWITCHABLE_METHOD_BODY,
            DotNames.METHOD_VALIDATED,
            DotNames.MICROMETER_COUNTED,
            DotNames.MICROMETER_TIMED,
            DotNames.MP_METRICS_COUNTED,
            DotNames.MP_METRICS_TIMED,
            DotNames.MP_METRICS_SIMPLY_TIMED,
            DotNames.MP_METRICS_METERED,
            DotNames.MP_METRICS_CONCURRENT_GAUGE,
            DotNames.OTEL_WITH_SPAN,
            DotNames.MICROMETER_OBSERVED);

    /**
     * One interceptor applies all the fault tolerance annotations of a method, so none of them can be taken away
     * alone.
     */
    private static final List<String> FAULT_TOLERANCE_PACKAGES = List.of("org.eclipse.microprofile.faulttolerance.",
            "io.smallrye.faulttolerance.api.");

    private InterceptorBindingDiscovery() {
    }

    static boolean isExcluded(DotName binding) {
        String name = binding.toString();
        return EXCLUDED_BINDINGS.contains(binding) || FAULT_TOLERANCE_PACKAGES.stream().anyMatch(name::startsWith);
    }

    /**
     * @param beans the beans once ArC has initialized them, because it does not know their intercepted methods before
     */
    static Map<Mutant, Switchability> mutants(IndexView rootIndex, ValidationContext beans,
            MutantSelection selection) {
        if (!selection.interceptorBindings()) {
            return Map.of();
        }
        Map<Mutant, Switchability> mutants = new TreeMap<>(MutantDiscovery.STABLE_ORDER);
        List<BeanInfo> usedAndRemoved = new ArrayList<>(beans.beans().collect());
        usedAndRemoved.addAll(beans.removedBeans().collect());
        for (BeanInfo bean : usedAndRemoved) {
            if (!bean.isClassBean() || bean.isInterceptor() || bean.getBeanClass() == null) {
                continue;
            }
            DotName beanClassDotName = bean.getBeanClass();
            ClassInfo beanClass = rootIndex.getClassByName(beanClassDotName);
            String beanClassName = beanClassDotName.toString();
            if (beanClass == null
                    || MutantDiscovery.isPartOfATestClass(rootIndex, beanClass)
                    || !selection.selects(beanClassName)) {
                continue;
            }
            for (Map.Entry<MethodInfo, Set<AnnotationInstance>> entry : bean.getInterceptedMethodsBindings()
                    .entrySet()) {
                MethodInfo method = entry.getKey();
                if ("<init>".equals(method.name()) || "<clinit>".equals(method.name())) {
                    continue;
                }
                ClassInfo declaring = method.declaringClass();
                String declaringName = declaring.name().toString();
                if (rootIndex.getClassByName(declaring.name()) == null
                        || MutantDiscovery.isPartOfATestClass(rootIndex, declaring)
                        || !selection.selects(declaringName)) {
                    continue;
                }
                for (AnnotationInstance binding : entry.getValue()) {
                    DotName bindingName = binding.name();
                    if (isExcluded(bindingName)) {
                        continue;
                    }
                    if (method.hasDeclaredAnnotation(bindingName)) {
                        mutants.put(new Mutant(declaringName, method.name(), method.descriptor(),
                                bindingName.toString(), ActiveMutant.ON_METHOD), switchability(method, bindingName));
                    } else if (declaring.hasDeclaredAnnotation(bindingName)
                            || beanClass.hasDeclaredAnnotation(bindingName)) {
                        mutants.put(new Mutant(declaringName, "", "", bindingName.toString(),
                                ActiveMutant.ON_CLASS), Switchability.SWITCHABLE);
                    }
                }
            }
        }
        return mutants;
    }

    /**
     * The binding of the class applies once the one of the method is gone. The interceptors were chosen for the
     * values of the one of the method, so a class that has other values cannot take its place at run time.
     */
    private static Switchability switchability(MethodInfo method, DotName binding) {
        AnnotationInstance ofTheClass = method.declaringClass().declaredAnnotation(binding);
        return ofTheClass == null || ofTheClass.equivalentTo(method.declaredAnnotation(binding))
                ? Switchability.SWITCHABLE
                : Switchability.SAME_KIND_ON_CLASS;
    }
}
