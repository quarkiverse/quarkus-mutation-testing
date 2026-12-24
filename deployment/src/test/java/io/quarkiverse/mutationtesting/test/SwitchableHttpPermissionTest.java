package io.quarkiverse.mutationtesting.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.MutantCoverage;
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

public class SwitchableHttpPermissionTest {

    private static final String ROLE_HEADER = "X-Role";

    @RegisterExtension
    static final QuarkusExtensionTest unitTest = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClasses(SecuredHttpEndpoints.class, RoleHeaderAuthentication.class))
            .overrideConfigKey("quarkus.http.auth.permission.admin.paths", "/admin/*")
            .overrideConfigKey("quarkus.http.auth.permission.admin.policy", "admin-role")
            .overrideConfigKey("quarkus.http.auth.policy.admin-role.roles-allowed", "admin")
            .overrideConfigKey("quarkus.http.auth.permission.private.paths", "/private/*")
            .overrideConfigKey("quarkus.http.auth.permission.private.policy", "authenticated")
            .overrideConfigKey("quarkus.http.auth.permission.fallback.paths", "/scoped/*")
            .overrideConfigKey("quarkus.http.auth.permission.fallback.policy", "authenticated")
            .overrideConfigKey("quarkus.http.auth.permission.scoped-admin.paths", "/scoped/admin")
            .overrideConfigKey("quarkus.http.auth.permission.scoped-admin.policy", "admin-role")
            .overrideConfigKey("quarkus.http.auth.permission.read.paths", "/document")
            .overrideConfigKey("quarkus.http.auth.permission.read.methods", "GET")
            .overrideConfigKey("quarkus.http.auth.permission.read.policy", "authenticated")
            .overrideConfigKey("quarkus.http.auth.permission.write.paths", "/document")
            .overrideConfigKey("quarkus.http.auth.permission.write.methods", "POST")
            .overrideConfigKey("quarkus.http.auth.permission.write.policy", "admin-role")
            .overrideConfigKey("quarkus.http.auth.policy.granting.roles-allowed", "admin")
            .overrideConfigKey("quarkus.http.auth.policy.granting.permissions.admin", "see:detail")
            .overrideConfigKey("quarkus.http.auth.permission.shared.paths", "/detail")
            .overrideConfigKey("quarkus.http.auth.permission.shared.shared", "true")
            .overrideConfigKey("quarkus.http.auth.permission.shared.policy", "authenticated")
            .overrideConfigKey("quarkus.http.auth.permission.granting.paths", "/detail")
            .overrideConfigKey("quarkus.http.auth.permission.granting.policy", "granting")
            .overrideConfigKey("quarkus.http.auth.permission.endpoint.paths", "/endpoint")
            .overrideConfigKey("quarkus.http.auth.permission.endpoint.applies-to", "jaxrs")
            .overrideConfigKey("quarkus.http.auth.permission.endpoint.policy", "authenticated");

    @AfterEach
    public void switchOff() {
        System.clearProperty(ActiveMutant.PROPERTY);
        System.clearProperty(MutantCoverage.FILE_PROPERTY);
        System.clearProperty(MutantCoverage.CURRENT_TEST_PROPERTY);
    }

    @Test
    public void removingRolePolicyPermissionOpensPathWhileLeavingOtherPathsSecured() {
        RestAssured.get("/admin/secret").then().statusCode(401);
        as("user").get("/admin/secret").then().statusCode(403);
        as("admin").get("/admin/secret").then().statusCode(200);
        RestAssured.get("/private/info").then().statusCode(401);
        as("user").get("/private/info").then().statusCode(200);

        System.setProperty(ActiveMutant.PROPERTY, "quarkus.http.auth.permission.admin:admin-role");

        RestAssured.get("/admin/secret").then().statusCode(200);
        as("user").get("/admin/secret").then().statusCode(200);
        RestAssured.get("/private/info").then().statusCode(401);
    }

    @Test
    public void removingAuthenticatedPermissionOpensPathToAnonymousCaller() {
        RestAssured.get("/private/info").then().statusCode(401);

        System.setProperty(ActiveMutant.PROPERTY, "quarkus.http.auth.permission.private:authenticated");

        RestAssured.get("/private/info").then().statusCode(200);
    }

    @Test
    public void removingMoreSpecificPermissionFallsBackToParentPathPermission() {
        as("user").get("/scoped/admin").then().statusCode(403);
        RestAssured.get("/scoped/admin").then().statusCode(401);

        System.setProperty(ActiveMutant.PROPERTY, "quarkus.http.auth.permission.scoped-admin:admin-role");

        RestAssured.get("/scoped/admin").then().statusCode(401);
        as("user").get("/scoped/admin").then().statusCode(200);
    }

    @Test
    public void removingPermissionOfOneMethodLeavesPathDeniedByPermissionOfAnotherMethod() {
        as("admin").get("/document").then().statusCode(200);

        System.setProperty(ActiveMutant.PROPERTY, "quarkus.http.auth.permission.read:authenticated");

        as("admin").get("/document").then().statusCode(403);
    }

    @Test
    public void removingSharedPermissionKeepsPermissionsGrantedByRemainingPolicy() {
        as("admin").get("/detail").then().statusCode(200).body(Matchers.is("true"));

        System.setProperty(ActiveMutant.PROPERTY, "quarkus.http.auth.permission.shared:authenticated");

        as("admin").get("/detail").then().statusCode(200).body(Matchers.is("true"));
        as("user").get("/detail").then().statusCode(403);
    }

    @Test
    public void removingPermissionOfJaxRsEndpointsOpensPath(@TempDir File tempDir) throws IOException {
        File coverage = new File(tempDir, "coverage.tsv");
        System.setProperty(MutantCoverage.FILE_PROPERTY, coverage.toString());
        System.setProperty(MutantCoverage.CURRENT_TEST_PROPERTY, SwitchableHttpPermissionTest.class.getName());

        RestAssured.get("/endpoint").then().statusCode(401);
        assertThat(Files.readAllLines(coverage.toPath(), StandardCharsets.UTF_8)).containsExactly(
                SwitchableHttpPermissionTest.class.getName() + "\tquarkus.http.auth.permission.endpoint");

        System.setProperty(ActiveMutant.PROPERTY, "quarkus.http.auth.permission.endpoint:authenticated");

        RestAssured.get("/endpoint").then().statusCode(200);
    }

    @Test
    public void recordsCoverageOnlyForPermissionsThatDecideAboutTheRequest(@TempDir File tempDir) throws IOException {
        File coverage = new File(tempDir, "coverage.tsv");
        System.setProperty(MutantCoverage.FILE_PROPERTY, coverage.toString());
        System.setProperty(MutantCoverage.CURRENT_TEST_PROPERTY, SwitchableHttpPermissionTest.class.getName());

        as("admin").get("/scoped/admin").then().statusCode(200);

        assertThat(Files.readAllLines(coverage.toPath(), StandardCharsets.UTF_8)).containsExactly(
                SwitchableHttpPermissionTest.class.getName() + "\tquarkus.http.auth.permission.scoped-admin");
    }

    @Test
    public void recordsCoverageForMatchedHttpPermission(@TempDir File tempDir) throws IOException {
        File coverage = new File(tempDir, "coverage.tsv");
        System.setProperty(MutantCoverage.FILE_PROPERTY, coverage.toString());
        System.setProperty(MutantCoverage.CURRENT_TEST_PROPERTY, SwitchableHttpPermissionTest.class.getName());

        as("admin").get("/admin/secret").then().statusCode(200);

        assertThat(Files.readAllLines(coverage.toPath(), StandardCharsets.UTF_8))
                .containsExactly(SwitchableHttpPermissionTest.class.getName() + "\tquarkus.http.auth.permission.admin");
    }

    private static RequestSpecification as(String role) {
        return RestAssured.given().header(ROLE_HEADER, role);
    }

    @Path("/")
    public static class SecuredHttpEndpoints {

        @Inject
        SecurityIdentity identity;

        @GET
        @Path("/admin/{item}")
        public String admin(@PathParam("item") String item) {
            return "admin-" + item;
        }

        @GET
        @Path("/private/{item}")
        public String privateEndpoint(@PathParam("item") String item) {
            return "private-" + item;
        }

        @GET
        @Path("/scoped/{item}")
        public String scoped(@PathParam("item") String item) {
            return "scoped-" + item;
        }

        @GET
        @Path("/document")
        public String document() {
            return "document";
        }

        @GET
        @Path("/detail")
        public Uni<Boolean> detail() {
            return identity.checkPermission(new StringPermission("see", "detail"));
        }

        @GET
        @Path("/endpoint")
        public String endpoint() {
            return "endpoint";
        }
    }

    @ApplicationScoped
    public static class RoleHeaderAuthentication implements HttpAuthenticationMechanism {

        @Override
        public Uni<SecurityIdentity> authenticate(RoutingContext context, IdentityProviderManager identityProviderManager) {
            String role = context.request().getHeader(ROLE_HEADER);
            if (role == null) {
                return Uni.createFrom().nullItem();
            }
            return Uni.createFrom().item(QuarkusSecurityIdentity.builder().setPrincipal(() -> role).addRole(role).build());
        }

        @Override
        public Uni<ChallengeData> getChallenge(RoutingContext context) {
            return Uni.createFrom().item(new ChallengeData(401, "WWW-Authenticate", "Role"));
        }
    }
}
