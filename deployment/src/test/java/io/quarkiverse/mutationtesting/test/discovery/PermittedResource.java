package io.quarkiverse.mutationtesting.test.discovery;

import java.security.Permission;

import jakarta.annotation.security.DenyAll;

import io.quarkus.security.PermissionChecker;
import io.quarkus.security.PermissionsAllowed;
import io.quarkus.security.identity.SecurityIdentity;

@PermissionsAllowed("read")
public class PermittedResource {

    @DenyAll
    public void blocked() {
    }

    @PermissionsAllowed({ "read", "write" })
    public static class Multiple {

        @DenyAll
        public void blocked() {
        }
    }

    @PermissionsAllowed(value = "read", params = "id")
    public static class WithParams {

        @DenyAll
        public void blocked(String id) {
        }
    }

    @PermissionsAllowed(value = "read", permission = CustomPermission.class)
    public static class WithCustomPermission {

        @DenyAll
        public void blocked() {
        }
    }

    @PermissionsAllowed("checked-with-arg")
    public static class CheckedWithArg {

        @DenyAll
        public void blocked(String id) {
        }

        @PermissionChecker("checked-with-arg")
        boolean canCheck(String id) {
            return id != null;
        }
    }

    @PermissionsAllowed("checked-identity-only")
    public static class CheckedWithIdentityOnly {

        @DenyAll
        public void blocked() {
        }

        @PermissionChecker("checked-identity-only")
        boolean canCheck(SecurityIdentity identity) {
            return !identity.isAnonymous();
        }
    }

    public static class CustomPermission extends Permission {

        private final String actions;

        public CustomPermission(String name, String... actions) {
            super(name);
            this.actions = String.join(",", actions);
        }

        @Override
        public boolean implies(Permission permission) {
            return false;
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof CustomPermission other && getName().equals(other.getName());
        }

        @Override
        public int hashCode() {
            return getName().hashCode();
        }

        @Override
        public String getActions() {
            return actions;
        }
    }
}
