package io.quarkiverse.mutationtesting.test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.enterprise.context.ApplicationScoped;

import io.smallrye.mutiny.Uni;

@ApplicationScoped
class MethodBodySampleBean {

    private final AtomicInteger sideEffects = new AtomicInteger();

    public void perform() {
        sideEffects.incrementAndGet();
    }

    public boolean isValid(String value) {
        sideEffects.incrementAndGet();
        return value != null && !value.isBlank();
    }

    public int count(int a, int b) {
        sideEffects.incrementAndGet();
        return a + b;
    }

    public String greet(String name) {
        sideEffects.incrementAndGet();
        return "Hello, " + name;
    }

    public List<String> items() {
        sideEffects.incrementAndGet();
        return List.of("a", "b");
    }

    public Optional<String> find(String key) {
        sideEffects.incrementAndGet();
        return Optional.of("found-" + key);
    }

    public Uni<String> greetAsync(String name) {
        sideEffects.incrementAndGet();
        return Uni.createFrom().item("Async, " + name);
    }

    public CompletionStage<String> stage(String name) {
        sideEffects.incrementAndGet();
        return CompletableFuture.completedFuture("Stage, " + name);
    }

    int sideEffects() {
        return sideEffects.get();
    }

    void reset() {
        sideEffects.set(0);
    }
}
