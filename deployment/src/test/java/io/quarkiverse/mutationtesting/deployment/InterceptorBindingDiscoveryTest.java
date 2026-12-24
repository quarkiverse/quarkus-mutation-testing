package io.quarkiverse.mutationtesting.deployment;

import static org.assertj.core.api.Assertions.assertThat;

import org.jboss.jandex.DotName;
import org.junit.jupiter.api.Test;

class InterceptorBindingDiscoveryTest {

    @Test
    void excludesDedicatedAndObservabilityBindingsByDefault() {
        assertThat(InterceptorBindingDiscovery.isExcluded(DotNames.TRANSACTIONAL)).isTrue();
        assertThat(InterceptorBindingDiscovery.isExcluded(DotNames.ROLES_ALLOWED)).isTrue();
        assertThat(InterceptorBindingDiscovery.isExcluded(DotNames.METHOD_VALIDATED)).isTrue();
        assertThat(InterceptorBindingDiscovery.isExcluded(DotNames.MICROMETER_COUNTED)).isTrue();
        assertThat(InterceptorBindingDiscovery.isExcluded(DotNames.MICROMETER_TIMED)).isTrue();
        assertThat(InterceptorBindingDiscovery.isExcluded(DotNames.OTEL_WITH_SPAN)).isTrue();
        assertThat(InterceptorBindingDiscovery.isExcluded(DotNames.MP_METRICS_METERED)).isTrue();
    }

    @Test
    void excludesFaultToleranceBecauseOneInterceptorAppliesAllItsAnnotations() {
        assertThat(InterceptorBindingDiscovery.isExcluded(
                DotName.createSimple("org.eclipse.microprofile.faulttolerance.Retry"))).isTrue();
        assertThat(InterceptorBindingDiscovery.isExcluded(
                DotName.createSimple("io.smallrye.faulttolerance.api.RateLimit"))).isTrue();
    }

    @Test
    void allowsFunctionalAndCustomInterceptorBindings() {
        assertThat(InterceptorBindingDiscovery.isExcluded(
                DotName.createSimple("io.quarkus.cache.CacheResult"))).isFalse();
        assertThat(InterceptorBindingDiscovery.isExcluded(
                DotName.createSimple("com.acme.AuditCall"))).isFalse();
    }
}
