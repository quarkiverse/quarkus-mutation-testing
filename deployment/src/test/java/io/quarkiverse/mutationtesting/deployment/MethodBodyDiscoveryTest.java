package io.quarkiverse.mutationtesting.deployment;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.stream.Stream;

import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.Index;
import org.jboss.jandex.MethodInfo;
import org.junit.jupiter.api.Test;

import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;

class MethodBodyDiscoveryTest {

    @Test
    void choosesReplacementLabelsByReturnTypeAndFiltersIneligibleMethods() throws IOException {
        Index index = Index.of(SampleService.class);
        ClassInfo clazz = index.getClassByName(DotName.createSimple(SampleService.class));

        assertThat(label(clazz, "perform")).isEqualTo("method-body(void)");
        assertThat(label(clazz, "performBoxed")).isEqualTo("method-body(void)");
        assertThat(label(clazz, "isReady")).isEqualTo("method-body(false)");
        assertThat(label(clazz, "isReadyBoxed")).isEqualTo("method-body(false)");
        assertThat(label(clazz, "count")).isEqualTo("method-body(0)");
        assertThat(label(clazz, "total")).isEqualTo("method-body(0)");
        assertThat(label(clazz, "boxedNumber")).isEqualTo("method-body(0)");
        assertThat(label(clazz, "findName")).isEqualTo("method-body(empty)");
        assertThat(label(clazz, "findCode")).isEqualTo("method-body(empty)");
        assertThat(label(clazz, "items")).isEqualTo("method-body(empty)");
        assertThat(label(clazz, "tags")).isEqualTo("method-body(empty)");
        assertThat(label(clazz, "attributes")).isEqualTo("method-body(empty)");
        assertThat(label(clazz, "stream")).isEqualTo("method-body(empty)");
        assertThat(label(clazz, "multi")).isEqualTo("method-body(empty)");
        assertThat(label(clazz, "uni")).isEqualTo("method-body(null)");
        assertThat(label(clazz, "stage")).isEqualTo("method-body(null)");
        assertThat(label(clazz, "greet")).isEqualTo("method-body(null)");

        assertThat(MethodBodyDiscovery.isEligibleMethod(method(clazz, "helper"))).isFalse();
        assertThat(MethodBodyDiscovery.isEligibleMethod(method(clazz, "staticHelper"))).isFalse();
        assertThat(MethodBodyDiscovery.isEligibleMethod(method(clazz, "finalMethod"))).isFalse();
        assertThat(MethodBodyDiscovery.isEligibleMethod(method(clazz, "toString"))).isFalse();
        assertThat(MethodBodyDiscovery.isEligibleMethod(method(clazz, "greet"))).isTrue();
    }

    private static String label(ClassInfo clazz, String name) {
        return MethodBodyDiscovery.replacementLabel(method(clazz, name).returnType());
    }

    private static MethodInfo method(ClassInfo clazz, String name) {
        return clazz.methods().stream().filter(m -> m.name().equals(name)).findFirst().orElseThrow();
    }

    @SuppressWarnings("unused")
    static class SampleService {

        void perform() {
        }

        Void performBoxed() {
            return null;
        }

        boolean isReady() {
            return true;
        }

        Boolean isReadyBoxed() {
            return Boolean.TRUE;
        }

        int count() {
            return 1;
        }

        long total() {
            return 1L;
        }

        Double boxedNumber() {
            return 1.0;
        }

        Optional<String> findName() {
            return Optional.empty();
        }

        OptionalInt findCode() {
            return OptionalInt.empty();
        }

        List<String> items() {
            return List.of();
        }

        Set<String> tags() {
            return Set.of();
        }

        Map<String, String> attributes() {
            return Map.of();
        }

        Stream<String> stream() {
            return Stream.empty();
        }

        Multi<String> multi() {
            return Multi.createFrom().empty();
        }

        Uni<String> uni() {
            return Uni.createFrom().nullItem();
        }

        CompletionStage<String> stage() {
            return null;
        }

        String greet() {
            return "hi";
        }

        private String helper() {
            return "secret";
        }

        static String staticHelper() {
            return "static";
        }

        final String finalMethod() {
            return "final";
        }

        @Override
        public String toString() {
            return "SampleService";
        }
    }
}
