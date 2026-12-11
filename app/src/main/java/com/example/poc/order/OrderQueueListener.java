package com.example.poc.order;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;

/**
 * Consumidor simples por polling. Em produção, troque por Spring Cloud AWS (@SqsListener)
 * e configure uma DLQ; aqui fica explícito o que acontece em cada chamada.
 */
@Component
@ConditionalOnProperty(name = "app.listener.enabled", havingValue = "true", matchIfMissing = true)
public class OrderQueueListener {

    private static final Logger log = LoggerFactory.getLogger(OrderQueueListener.class);

    private final SqsClient sqs;
    private final QueueUrlProvider queueUrl;
    private final OrderProcessor processor;
    private final ObjectMapper mapper;

    public OrderQueueListener(SqsClient sqs, QueueUrlProvider queueUrl, OrderProcessor processor, ObjectMapper mapper) {
        this.sqs = sqs;
        this.queueUrl = queueUrl;
        this.processor = processor;
        this.mapper = mapper;
    }

    @Scheduled(fixedDelayString = "${app.listener.poll-delay-ms:500}")
    public void poll() {
        List<Message> messages;
        try {
            messages = sqs.receiveMessage(r -> r.queueUrl(queueUrl.get())
                    .maxNumberOfMessages(10)
                    .waitTimeSeconds(1)).messages();
        } catch (RuntimeException e) {
            log.warn("Falha ao ler a fila: {}", e.getMessage());
            return;
        }

        for (Message message : messages) {
            try {
                OrderEvent event = mapper.readValue(message.body(), OrderEvent.class);
                processor.process(event);
                sqs.deleteMessage(r -> r.queueUrl(queueUrl.get()).receiptHandle(message.receiptHandle()));
            } catch (Exception e) {
                // Não apaga: a mensagem volta após o visibility timeout (e iria para a DLQ, se houver).
                log.error("Falha ao processar mensagem {}: {}", message.messageId(), e.getMessage(), e);
            }
        }
    }
}
