package io.quarkiverse.mutationtesting.deployment;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Stream;

import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.security.RolesAllowed;
import jakarta.interceptor.Interceptor;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;

import org.jboss.jandex.DotName;

import io.quarkiverse.mutationtesting.SuppressMutant;
import io.quarkiverse.mutationtesting.runtime.SwitchableMethodBody;
import io.quarkiverse.mutationtesting.runtime.SwitchableTransactional;
import io.quarkus.security.Authenticated;
import io.quarkus.security.PermissionChecker;
import io.quarkus.security.PermissionsAllowed;
import io.quarkus.security.StringPermission;
import io.quarkus.security.identity.SecurityIdentity;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;

final class DotNames {

    static final DotName ROLES_ALLOWED = DotName.createSimple(RolesAllowed.class);
    static final DotName DENY_ALL = DotName.createSimple(DenyAll.class);
    static final DotName PERMIT_ALL = DotName.createSimple(PermitAll.class);
    static final DotName AUTHENTICATED = DotName.createSimple(Authenticated.class);
    static final DotName PERMISSIONS_ALLOWED = DotName.createSimple(PermissionsAllowed.class);
    static final DotName PERMISSIONS_ALLOWED_LIST = DotName.createSimple(PermissionsAllowed.List.class);
    static final DotName STRING_PERMISSION = DotName.createSimple(StringPermission.class);
    static final DotName PERMISSION_CHECKER = DotName.createSimple(PermissionChecker.class);
    static final DotName SECURITY_IDENTITY = DotName.createSimple(SecurityIdentity.class);

    static final DotName TRANSACTIONAL = DotName.createSimple(Transactional.class);
    static final DotName SWITCHABLE_TRANSACTIONAL = DotName.createSimple(SwitchableTransactional.class);
    static final DotName SWITCHABLE_METHOD_BODY = DotName.createSimple(SwitchableMethodBody.class);
    static final DotName INTERCEPTOR = DotName.createSimple(Interceptor.class);

    static final DotName JAVA_LANG_VOID = DotName.createSimple(Void.class);
    static final DotName JAVA_LANG_BOOLEAN = DotName.createSimple(Boolean.class);
    static final DotName JAVA_LANG_BYTE = DotName.createSimple(Byte.class);
    static final DotName JAVA_LANG_SHORT = DotName.createSimple(Short.class);
    static final DotName JAVA_LANG_INTEGER = DotName.createSimple(Integer.class);
    static final DotName JAVA_LANG_LONG = DotName.createSimple(Long.class);
    static final DotName JAVA_LANG_FLOAT = DotName.createSimple(Float.class);
    static final DotName JAVA_LANG_DOUBLE = DotName.createSimple(Double.class);
    static final DotName JAVA_LANG_CHARACTER = DotName.createSimple(Character.class);
    static final DotName JAVA_UTIL_OPTIONAL = DotName.createSimple(Optional.class);
    static final DotName JAVA_UTIL_OPTIONAL_INT = DotName.createSimple(OptionalInt.class);
    static final DotName JAVA_UTIL_OPTIONAL_LONG = DotName.createSimple(OptionalLong.class);
    static final DotName JAVA_UTIL_OPTIONAL_DOUBLE = DotName.createSimple(OptionalDouble.class);
    static final DotName JAVA_UTIL_LIST = DotName.createSimple(List.class);
    static final DotName JAVA_UTIL_SET = DotName.createSimple(Set.class);
    static final DotName JAVA_UTIL_MAP = DotName.createSimple(Map.class);
    static final DotName JAVA_UTIL_COLLECTION = DotName.createSimple(Collection.class);
    static final DotName JAVA_LANG_ITERABLE = DotName.createSimple(Iterable.class);
    static final DotName JAVA_UTIL_STREAM = DotName.createSimple(Stream.class);
    static final DotName JAVA_UTIL_CONCURRENT_COMPLETION_STAGE = DotName.createSimple(CompletionStage.class);
    static final DotName JAVA_UTIL_CONCURRENT_COMPLETABLE_FUTURE = DotName.createSimple(CompletableFuture.class);
    static final DotName MUTINY_UNI = DotName.createSimple(Uni.class);
    static final DotName MUTINY_MULTI = DotName.createSimple(Multi.class);

    static final DotName VALID = DotName.createSimple(Valid.class);
    static final DotName METHOD_VALIDATED = DotName
            .createSimple("io.quarkus.hibernate.validator.runtime.interceptor.MethodValidated");

    static final DotName MICROMETER_COUNTED = DotName.createSimple("io.micrometer.core.annotation.Counted");
    static final DotName MICROMETER_TIMED = DotName.createSimple("io.micrometer.core.annotation.Timed");
    static final DotName MICROMETER_OBSERVED = DotName.createSimple("io.micrometer.observation.annotation.Observed");
    static final DotName MP_METRICS_COUNTED = DotName.createSimple("org.eclipse.microprofile.metrics.annotation.Counted");
    static final DotName MP_METRICS_TIMED = DotName.createSimple("org.eclipse.microprofile.metrics.annotation.Timed");
    static final DotName MP_METRICS_SIMPLY_TIMED = DotName
            .createSimple("org.eclipse.microprofile.metrics.annotation.SimplyTimed");
    static final DotName MP_METRICS_METERED = DotName.createSimple("org.eclipse.microprofile.metrics.annotation.Metered");
    static final DotName MP_METRICS_CONCURRENT_GAUGE = DotName
            .createSimple("org.eclipse.microprofile.metrics.annotation.ConcurrentGauge");
    static final DotName OTEL_WITH_SPAN = DotName.createSimple("io.opentelemetry.instrumentation.annotations.WithSpan");

    static final DotName SUPPRESS_MUTANT = DotName.createSimple(SuppressMutant.class);
    static final DotName SUPPRESS_MUTANT_LIST = DotName.createSimple(SuppressMutant.List.class);

    /**
     * Named by a string because the test framework is not there when the application is not built for tests.
     */
    static final DotName QUARKUS_TEST = DotName.createSimple("io.quarkus.test.junit.QuarkusTest");

    private DotNames() {
    }
}
