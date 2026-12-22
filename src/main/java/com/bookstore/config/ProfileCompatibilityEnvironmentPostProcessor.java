package com.bookstore.config;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Requires one supported profile and rejects mixed development and production
 * configuration before the application context starts.
 */
public class ProfileCompatibilityEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final Set<String> SUPPORTED_PROFILES = Set.of("dev", "prod", "test", "it");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Set<String> active = new LinkedHashSet<>(Arrays.asList(environment.getActiveProfiles()));
        Set<String> selected = new LinkedHashSet<>();
        for (String profile : active) {
            if (SUPPORTED_PROFILES.contains(profile)) {
                selected.add(profile);
            }
        }

        if (selected.isEmpty()) {
            throw new IllegalStateException(
                    "Activate exactly one Spring profile: dev, prod, test, or it. "
                            + "No profile is active by default.");
        }

        if (selected.size() > 1) {
            throw new IllegalStateException(
                    "Incompatible Spring profiles: " + selected
                            + ". Activate exactly one of dev, prod, test, or it.");
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
