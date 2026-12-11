package com.example.poc.order;

import org.springframework.stereotype.Component;

import com.example.poc.config.ResourceProperties;

import software.amazon.awssdk.services.sqs.SqsClient;

/** Resolve (e memoriza) a URL da fila a partir do nome. */
@Component
public class QueueUrlProvider {

    private final SqsClient sqs;
    private final String queueName;
    private volatile String queueUrl;

    public QueueUrlProvider(SqsClient sqs, ResourceProperties resources) {
        this.sqs = sqs;
        this.queueName = resources.queueName();
    }

    public String get() {
        String url = queueUrl;
        if (url == null) {
            url = sqs.getQueueUrl(r -> r.queueName(queueName)).queueUrl();
            queueUrl = url;
        }
        return url;
    }
}
