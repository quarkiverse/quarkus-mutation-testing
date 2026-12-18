package io.quarkiverse.mutationtesting.deployment;

import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.security.RolesAllowed;
import jakarta.interceptor.Interceptor;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;

import org.jboss.jandex.DotName;

import io.quarkiverse.mutationtesting.SuppressMutant;
import io.quarkiverse.mutationtesting.runtime.SwitchableTransactional;
import io.quarkus.security.Authenticated;
import io.quarkus.security.PermissionChecker;
import io.quarkus.security.PermissionsAllowed;
import io.quarkus.security.StringPermission;

final class DotNames {

    static final DotName ROLES_ALLOWED = DotName.createSimple(RolesAllowed.class);
    static final DotName DENY_ALL = DotName.createSimple(DenyAll.class);
    static final DotName PERMIT_ALL = DotName.createSimple(PermitAll.class);
    static final DotName AUTHENTICATED = DotName.createSimple(Authenticated.class);
    static final DotName PERMISSIONS_ALLOWED = DotName.createSimple(PermissionsAllowed.class);
    static final DotName PERMISSIONS_ALLOWED_LIST = DotName.createSimple(PermissionsAllowed.List.class);
    static final DotName STRING_PERMISSION = DotName.createSimple(StringPermission.class);
    static final DotName PERMISSION_CHECKER = DotName.createSimple(PermissionChecker.class);
    static final DotName SECURITY_IDENTITY = DotName.createSimple(io.quarkus.security.identity.SecurityIdentity.class);

    static final DotName TRANSACTIONAL = DotName.createSimple(Transactional.class);
    static final DotName SWITCHABLE_TRANSACTIONAL = DotName.createSimple(SwitchableTransactional.class);
    static final DotName INTERCEPTOR = DotName.createSimple(Interceptor.class);

    static final DotName VALID = DotName.createSimple(Valid.class);

    static final DotName SUPPRESS_MUTANT = DotName.createSimple(SuppressMutant.class);
    static final DotName SUPPRESS_MUTANT_LIST = DotName.createSimple(SuppressMutant.List.class);

    /**
     * Named by a string because the test framework is not there when the application is not built for tests.
     */
    static final DotName QUARKUS_TEST = DotName.createSimple("io.quarkus.test.junit.QuarkusTest");

    private DotNames() {
    }
}
