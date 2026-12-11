package com.example.poc.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.resources")
public record ResourceProperties(String queueName, String tableName, String bucketName) {
}
