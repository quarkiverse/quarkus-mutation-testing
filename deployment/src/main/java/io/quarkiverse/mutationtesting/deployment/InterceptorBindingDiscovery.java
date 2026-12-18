package io.quarkiverse.mutationtesting.deployment;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.Switchability;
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
            DotNames.OTEL_WITH_SPAN);

    private InterceptorBindingDiscovery() {
    }

    static boolean isExcluded(DotName binding) {
        return EXCLUDED_BINDINGS.contains(binding);
    }

    static Map<Mutant, Switchability> mutants(IndexView rootIndex, Collection<BeanInfo> beans,
            MutantSelection selection) {
        if (!selection.interceptorBindings()) {
            return Map.of();
        }
        Set<Mutant> discovered = new LinkedHashSet<>();
        for (BeanInfo bean : beans) {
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
                        discovered.add(new Mutant(declaringName, method.name(), method.descriptor(),
                                bindingName.toString(), ActiveMutant.ON_METHOD));
                    } else if (declaring.hasDeclaredAnnotation(bindingName)
                            || beanClass.hasDeclaredAnnotation(bindingName)) {
                        discovered.add(new Mutant(declaringName, "", "", bindingName.toString(),
                                ActiveMutant.ON_CLASS));
                    }
                }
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
