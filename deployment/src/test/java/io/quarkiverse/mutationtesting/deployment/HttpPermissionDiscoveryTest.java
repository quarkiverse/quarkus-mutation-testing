package io.quarkiverse.mutationtesting.deployment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.Switchability;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;

class HttpPermissionDiscoveryTest {

    @Test
    void discoversEnabledPermissionsWithPathsExceptPermitInDeterministicOrder() {
        SmallRyeConfigBuilder builder = new SmallRyeConfigBuilder()
                .withSources(new PropertiesConfigSource(Map.of(
                        "quarkus.http.auth.permission.public.paths", "/public/*",
                        "quarkus.http.auth.permission.public.policy", "permit",
                        "quarkus.http.auth.permission.disabled.paths", "/disabled/*",
                        "quarkus.http.auth.permission.disabled.policy", "authenticated",
                        "quarkus.http.auth.permission.disabled.enabled", "false",
                        "quarkus.http.auth.permission.nopath.policy", "authenticated",
                        "quarkus.http.auth.permission.zeta.paths", "/zeta/*",
                        "quarkus.http.auth.permission.zeta.policy", "authenticated",
                        "quarkus.http.auth.permission.\"my.admin\".paths", "/admin/*",
                        "quarkus.http.auth.permission.\"my.admin\".policy", "admin-role"),
                        "test", 100));

        Map<Mutant, Switchability> mutants = HttpPermissionDiscovery.mutants(builder.build());

        assertThat(mutants.keySet()).containsExactly(
                new Mutant("quarkus.http.auth.permission", "my.admin", "", "admin-role", ActiveMutant.ON_CONFIG),
                new Mutant("quarkus.http.auth.permission", "zeta", "", "authenticated", ActiveMutant.ON_CONFIG));
        assertThat(mutants.keySet()).map(Mutant::name).containsExactly(
                "quarkus.http.auth.permission.my.admin:admin-role",
                "quarkus.http.auth.permission.zeta:authenticated");
        assertThat(mutants.values()).containsOnly(Switchability.SWITCHABLE);
    }
}
