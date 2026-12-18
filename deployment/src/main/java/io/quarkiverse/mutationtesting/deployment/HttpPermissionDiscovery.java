package io.quarkiverse.mutationtesting.deployment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.eclipse.microprofile.config.Config;

import io.quarkiverse.mutationtesting.runtime.ActiveMutant;
import io.quarkiverse.mutationtesting.runtime.Mutant;
import io.quarkiverse.mutationtesting.runtime.Switchability;

/**
 * Finds configured {@code quarkus.http.auth.permission.*} entries that restrict paths so mutation testing can
 * check whether tests notice when a permission entry is removed.
 */
final class HttpPermissionDiscovery {

    static final String PREFIX = "quarkus.http.auth.permission";

    private static final String POLICY_SUFFIX = ".policy";
    private static final String ENABLED_SUFFIX = ".enabled";
    private static final String PATHS_SUFFIX = ".paths";

    private HttpPermissionDiscovery() {
    }

    static Map<Mutant, Switchability> mutants(Config config) {
        String dottedPrefix = PREFIX + ".";
        Map<String, String> discovered = new TreeMap<>();
        for (String property : config.getPropertyNames()) {
            if (!property.startsWith(dottedPrefix) || !property.endsWith(POLICY_SUFFIX)) {
                continue;
            }
            String raw = property.substring(dottedPrefix.length(), property.length() - POLICY_SUFFIX.length());
            String name = unquote(raw);
            if (name == null) {
                continue;
            }
            boolean enabled = config.getOptionalValue(dottedPrefix + raw + ENABLED_SUFFIX, Boolean.class)
                    .orElse(true);
            if (!enabled) {
                continue;
            }
            List<String> paths = config.getOptionalValues(dottedPrefix + raw + PATHS_SUFFIX, String.class)
                    .orElse(List.of());
            if (paths.isEmpty()) {
                continue;
            }
            String policy = config.getOptionalValue(property, String.class).map(String::trim).orElse("");
            if (policy.isEmpty() || "permit".equalsIgnoreCase(policy)) {
                continue;
            }
            discovered.putIfAbsent(name, policy);
        }
        Map<Mutant, Switchability> mutants = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : discovered.entrySet()) {
            mutants.put(new Mutant(PREFIX, entry.getKey(), "", entry.getValue(), ActiveMutant.ON_CONFIG),
                    Switchability.SWITCHABLE);
        }
        return mutants;
    }

    private static String unquote(String raw) {
        if (raw.isEmpty()) {
            return null;
        }
        if (raw.startsWith("\"") && raw.endsWith("\"") && raw.length() > 1) {
            return raw.substring(1, raw.length() - 1);
        }
        return raw.indexOf('.') >= 0 ? null : raw;
    }
}
