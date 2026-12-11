package com.example.poc.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.aws")
public record AwsProperties(String region, String endpoint, String caBundle) {

    public boolean hasEndpoint() {
        return endpoint != null && !endpoint.isBlank();
    }

    public boolean hasCaBundle() {
        return caBundle != null && !caBundle.isBlank();
    }
}
