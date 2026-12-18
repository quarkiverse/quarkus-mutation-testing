package io.quarkiverse.mutationtesting.test;

import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.RolesAllowed;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkus.security.Authenticated;
import io.quarkus.security.PermissionsAllowed;
import io.quarkus.security.StringPermission;
import io.quarkus.security.identity.IdentityProviderManager;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.quarkus.test.QuarkusExtensionTest;
import io.quarkus.vertx.http.runtime.security.ChallengeData;
import io.quarkus.vertx.http.runtime.security.HttpAuthenticationMechanism;
import io.restassured.RestAssured;
import io.restassured.specification.RequestSpecification;
import io.smallrye.mutiny.Uni;
import io.vertx.ext.web.RoutingContext;

public class ClassLevelSecuritySwitchTest {

    private static final String ROLE_HEADER = "X-Role";
    private static final String PERMISSIONS_HEADER = "X-Permissions";

    @RegisterExtension
    static final QuarkusExtensionTest unitTest = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClasses(UsersResource.class, MembersResource.class,
                    ConfiguredRoleResource.class, PermissionsResource.class, MultiplePermissionsResource.class,
                    RoleHeaderAuthentication.class))
            .overrideConfigKey("app.role", "user");

    @AfterEach
    public void switchOff() {
        System.clearProperty(ActiveMutant.PROPERTY);
    }

    @Test
    public void theRolesOfTheClassApplyWhileTheMutantRemovesTheRolesOfTheMethod() {
        as("user").get("/users/admin").then().statusCode(403);

        System.setProperty(ActiveMutant.PROPERTY, UsersResource.class.getName() + "#admin:" + RolesAllowed.class.getName());

        as("user").get("/users/admin").then().statusCode(200);
        as("guest").get("/users/admin").then().statusCode(403);
        RestAssured.get("/users/admin").then().statusCode(401);
    }

    @Test
    public void authenticatedOfTheClassAppliesWhileTheMutantRemovesDenyAllOfTheMethod() {
        as("guest").get("/members/denied").then().statusCode(403);

        System.setProperty(ActiveMutant.PROPERTY, MembersResource.class.getName() + "#denied:" + DenyAll.class.getName());

        as("guest").get("/members/denied").then().statusCode(200);
        RestAssured.get("/members/denied").then().statusCode(401);
    }

    @Test
    public void theRolesOfTheClassThatComeFromTheConfigurationApplyWhileTheMutantIsActive() {
        as("user").get("/configured/denied").then().statusCode(403);

        System.setProperty(ActiveMutant.PROPERTY,
                ConfiguredRoleResource.class.getName() + "#denied:" + DenyAll.class.getName());

        as("user").get("/configured/denied").then().statusCode(200);
        as("guest").get("/configured/denied").then().statusCode(403);
    }

    @Test
    public void activeMutantRemovesSecurityOfTheClassForMethodsWithoutTheirOwnAnnotation() {
        RestAssured.get("/users/open").then().statusCode(401);
        as("guest").get("/users/open").then().statusCode(403);
        as("user").get("/users/open").then().statusCode(200);

        System.setProperty(ActiveMutant.PROPERTY, UsersResource.class.getName() + ":" + RolesAllowed.class.getName());

        RestAssured.get("/users/open").then().statusCode(200);
        as("guest").get("/users/open").then().statusCode(200);
        as("user").get("/users/admin").then().statusCode(403);
        RestAssured.get("/users/admin").then().statusCode(401);
    }

    @Test
    public void thePermissionsOfTheClassApplyWhileTheMutantIsActive() {
        withPermissions("orders:read").get("/permissions/denied").then().statusCode(403);

        System.setProperty(ActiveMutant.PROPERTY,
                PermissionsResource.class.getName() + "#denied:" + DenyAll.class.getName());

        withPermissions("orders:read").get("/permissions/denied").then().statusCode(200);
        withPermissions("other").get("/permissions/denied").then().statusCode(403);
        RestAssured.get("/permissions/denied").then().statusCode(401);
    }

    @Test
    public void multiplePermissionsOfTheClassApplyWhileTheMutantIsActive() {
        withPermissions("read,write").get("/multiple-permissions/denied").then().statusCode(403);

        System.setProperty(ActiveMutant.PROPERTY,
                MultiplePermissionsResource.class.getName() + "#denied:" + DenyAll.class.getName());

        withPermissions("read,write").get("/multiple-permissions/denied").then().statusCode(200);
        withPermissions("write").get("/multiple-permissions/denied").then().statusCode(200);
        withPermissions("other").get("/multiple-permissions/denied").then().statusCode(403);
        RestAssured.get("/multiple-permissions/denied").then().statusCode(401);
    }

    private static RequestSpecification as(String role) {
        return RestAssured.given().header(ROLE_HEADER, role);
    }

    private static RequestSpecification withPermissions(String permissions) {
        return RestAssured.given().header(PERMISSIONS_HEADER, permissions);
    }

    @Path("/users")
    @RolesAllowed("user")
    public static class UsersResource {

        @GET
        @Path("/admin")
        @RolesAllowed("admin")
        public String admin() {
            return "admin";
        }

        @GET
        @Path("/open")
        public String openToUsers() {
            return "open";
        }
    }

    @Path("/members")
    @Authenticated
    public static class MembersResource {

        @GET
        @Path("/denied")
        @DenyAll
        public String denied() {
            return "denied";
        }
    }

    @Path("/configured")
    @RolesAllowed("${app.role}")
    public static class ConfiguredRoleResource {

        @GET
        @Path("/denied")
        @DenyAll
        public String denied() {
            return "denied";
        }
    }

    @Path("/permissions")
    @PermissionsAllowed("orders:read")
    public static class PermissionsResource {

        @GET
        @Path("/denied")
        @DenyAll
        public String denied() {
            return "denied";
        }
    }

    @Path("/multiple-permissions")
    @PermissionsAllowed({ "read", "write" })
    public static class MultiplePermissionsResource {

        @GET
        @Path("/denied")
        @DenyAll
        public String denied() {
            return "denied";
        }
    }

    /**
     * Signs in whoever sends a role or permissions in headers, so that a test can tell a request without an
     * identity from one with the wrong role or permissions.
     */
    @ApplicationScoped
    public static class RoleHeaderAuthentication implements HttpAuthenticationMechanism {

        @Override
        public Uni<SecurityIdentity> authenticate(RoutingContext context, IdentityProviderManager identityProviderManager) {
            String role = context.request().getHeader(ROLE_HEADER);
            String permissions = context.request().getHeader(PERMISSIONS_HEADER);
            if (role == null && permissions == null) {
                return Uni.createFrom().nullItem();
            }
            QuarkusSecurityIdentity.Builder builder = QuarkusSecurityIdentity.builder()
                    .setPrincipal(() -> role != null ? role : "user");
            if (role != null) {
                builder.addRole(role);
            }
            if (permissions != null) {
                for (String permission : permissions.split(",")) {
                    String trimmed = permission.trim();
                    int separator = trimmed.indexOf(PermissionsAllowed.PERMISSION_TO_ACTION_SEPARATOR);
                    if (separator >= 0) {
                        builder.addPermission(new StringPermission(trimmed.substring(0, separator),
                                trimmed.substring(separator + 1)));
                    } else {
                        builder.addPermission(new StringPermission(trimmed));
                    }
                }
            }
            return Uni.createFrom().item(builder.build());
        }

        @Override
        public Uni<ChallengeData> getChallenge(RoutingContext context) {
            return Uni.createFrom().item(new ChallengeData(401, "WWW-Authenticate", "Role"));
        }
    }
}
