package io.quarkiverse.mutationtesting.deployment;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.AnnotationValue;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.Type;

import io.quarkus.security.PermissionsAllowed;

/**
 * The security annotation of a class, which applies to a method once the one of the method is gone.
 */
final class ClassSecurity {

    private static final Set<DotName> CHECKED_WITHOUT_THE_METHOD = Set.of(
            DotNames.ROLES_ALLOWED,
            DotNames.DENY_ALL,
            DotNames.PERMIT_ALL,
            DotNames.AUTHENTICATED);

    private ClassSecurity() {
    }

    /**
     * Whether the security annotation on the class can depend on the secured method (its parameters, a custom
     * permission class, or a {@link io.quarkus.security.PermissionChecker} taking method arguments), so that the
     * class check cannot be reused when a method's own security annotation is removed.
     */
    static boolean dependsOnTheMethod(IndexView index, ClassInfo declaring) {
        for (AnnotationInstance permissionsAllowed : permissionsAllowedOn(declaring)) {
            if (dependsOnTheMethod(index, permissionsAllowed)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The security annotations of the indexed classes whose check can be registered and reused for every method
     * of the class when its own security annotation is removed.
     */
    static List<AnnotationInstance> checkedWithoutTheMethod(IndexView index) {
        List<AnnotationInstance> found = new ArrayList<>();
        for (ClassInfo declaring : index.getKnownClasses()) {
            List<AnnotationInstance> permissions = permissionsAllowedOn(declaring);
            if (!permissions.isEmpty()) {
                if (!dependsOnTheMethod(index, declaring)) {
                    found.addAll(permissions);
                }
                continue;
            }
            for (AnnotationInstance annotation : declaring.declaredAnnotations()) {
                if (CHECKED_WITHOUT_THE_METHOD.contains(annotation.name())) {
                    found.add(annotation);
                    break;
                }
            }
        }
        return found;
    }

    private static List<AnnotationInstance> permissionsAllowedOn(ClassInfo declaring) {
        List<AnnotationInstance> found = new ArrayList<>();
        for (AnnotationInstance annotation : declaring.declaredAnnotations()) {
            if (DotNames.PERMISSIONS_ALLOWED.equals(annotation.name())) {
                found.add(annotation);
            } else if (DotNames.PERMISSIONS_ALLOWED_LIST.equals(annotation.name()) && annotation.value() != null) {
                for (AnnotationInstance nested : annotation.value().asNestedArray()) {
                    found.add(AnnotationInstance.create(DotNames.PERMISSIONS_ALLOWED, declaring, nested.values()));
                }
            }
        }
        return found;
    }

    private static boolean dependsOnTheMethod(IndexView index, AnnotationInstance permissionsAllowed) {
        AnnotationValue params = permissionsAllowed.value("params");
        if (params != null) {
            for (String param : params.asStringArray()) {
                if (!PermissionsAllowed.AUTODETECTED.equals(param)) {
                    return true;
                }
            }
        }
        AnnotationValue permissionClass = permissionsAllowed.value("permission");
        if (permissionClass != null && !DotNames.STRING_PERMISSION.equals(permissionClass.asClass().name())) {
            return true;
        }
        AnnotationValue values = permissionsAllowed.value();
        if (values == null) {
            return false;
        }
        String[] entries = values.asStringArray();
        for (AnnotationInstance checker : index.getAnnotations(DotNames.PERMISSION_CHECKER)) {
            if (checker.target().kind() != AnnotationTarget.Kind.METHOD || checker.value() == null) {
                continue;
            }
            String checkerName = checker.value().asString();
            if (matchesPermission(entries, checkerName)) {
                for (Type paramType : checker.target().asMethod().parameterTypes()) {
                    if (!DotNames.SECURITY_IDENTITY.equals(paramType.name())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean matchesPermission(String[] entries, String checkerName) {
        for (String entry : entries) {
            if (entry.equals(checkerName)) {
                return true;
            }
            int separator = entry.indexOf(PermissionsAllowed.PERMISSION_TO_ACTION_SEPARATOR);
            if (separator >= 0 && entry.substring(0, separator).equals(checkerName)) {
                return true;
            }
        }
        return false;
    }
}
