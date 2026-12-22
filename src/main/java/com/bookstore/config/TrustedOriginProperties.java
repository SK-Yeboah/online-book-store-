package com.bookstore.config;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.validation.annotation.Validated;

import jakarta.annotation.PostConstruct;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

/**
 * Trusted browser origins shared by HTTP CORS and the WebSocket handshake.
 * Structural checks always apply. The production profile additionally requires
 * HTTPS hostnames and rejects localhost and literal IP addresses.
 */
@Validated
@ConfigurationProperties(prefix = "cors")
public class TrustedOriginProperties {

    @NotEmpty(message = "At least one origin must be configured")
    private List<@NotBlank String> allowedOrigins = List.of();

    private Environment environment;

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }

    @Autowired
    void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @AssertTrue(message = "Trusted origins must be valid HTTP or HTTPS origins without wildcards, paths or credentials")
    public boolean isOriginConfiguredValid() {
        if (allowedOrigins == null || allowedOrigins.isEmpty()) {
            return false;
        }
        return allowedOrigins.stream().allMatch(this::isStructurallyValid);
    }

    @PostConstruct
    void enforceProductionPolicy() {
        if (environment != null && environment.acceptsProfiles(Profiles.of("prod"))) {
            for (String origin : allowedOrigins) {
                if (!isProductionOrigin(origin)) {
                    throw new IllegalStateException(
                            "Production trusted origins must be HTTPS hostnames and must not use localhost, loopback, or literal IP addresses");
                }
            }
        }
    }

    boolean isStructurallyValid(String origin) {
        if (origin == null || origin.isBlank() || origin.contains("*")) {
            return false;
        }

        try {
            URI uri = URI.create(origin.trim());
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && (uri.getRawPath() == null || uri.getRawPath().isEmpty())
                    && uri.getRawQuery() == null
                    && uri.getRawFragment() == null
                    && uri.getPort() != 0
                    && uri.getPort() <= 65535
                    && !origin.endsWith(":");
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    boolean isProductionOrigin(String origin) {
        if (!isStructurallyValid(origin)) {
            return false;
        }

        URI uri = URI.create(origin.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }

        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return !isLocalOrLoopback(host) && !isLiteralIp(host);
    }

    private static boolean isLocalOrLoopback(String host) {
        return "localhost".equals(host)
                || host.endsWith(".localhost")
                || "127.0.0.1".equals(host)
                || "::1".equals(host)
                || "0:0:0:0:0:0:0:1".equals(host);
    }

    private static boolean isLiteralIp(String host) {
        if (host.indexOf(':') >= 0) {
            return true;
        }
        if (!host.matches("\\d{1,3}(?:\\.\\d{1,3}){3}")) {
            return false;
        }
        try {
            InetAddress address = InetAddress.getByName(host);
            return address.getHostAddress().equals(host);
        } catch (UnknownHostException ex) {
            return false;
        }
    }
}
