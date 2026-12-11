package com.example.poc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.example.poc.order.OrderEvent;
import com.example.poc.order.OrderProcessor;
import com.example.poc.order.OrderRepository;
import com.example.poc.order.QueueUrlProvider;
import com.example.poc.order.ReceiptStore;
import com.fasterxml.jackson.databind.ObjectMapper;

import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Teste de ponta a ponta contra o AWS Emulator: SQS -> listener -> DynamoDB + S3.
 * Só roda quando o endpoint aponta para 127.0.0.1 (nunca contra uma conta real).
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "AWS_ENDPOINT_URL", matches = "https://127\\.0\\.0\\.1:\\d+")
class OrderFlowIntegrationTest {

    @Autowired SqsClient sqs;
    @Autowired QueueUrlProvider queueUrl;
    @Autowired OrderRepository repository;
    @Autowired ReceiptStore receipts;
    @Autowired OrderProcessor processor;
    @Autowired ObjectMapper mapper;

    @Test
    void mensagemNaFilaViraPedidoNoDynamoEComprovanteNoS3() throws Exception {
        String orderId = "it-" + UUID.randomUUID();
        OrderEvent event = new OrderEvent(orderId, "Maria", new BigDecimal("199.90"));

        String body = json(event);
        sqs.sendMessage(r -> r.queueUrl(queueUrl.get()).messageBody(body));

        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(300)).untilAsserted(() -> {
            var item = repository.find(orderId);
            assertThat(item).as("pedido no DynamoDB").isPresent();
            assertThat(item.get().get("customer").s()).isEqualTo("Maria");
            // DynamoDB normaliza números (199.90 -> 199.9): compare por valor, não por texto.
            assertThat(new BigDecimal(item.get().get("amount").n())).isEqualByComparingTo("199.90");
            assertThat(receipts.exists(orderId)).as("comprovante no S3").isTrue();
        });
    }

    @Test
    void reprocessarAMesmaMensagemEhIdempotente() {
        String orderId = "it-dup-" + UUID.randomUUID();
        OrderEvent event = new OrderEvent(orderId, "João", new BigDecimal("50.00"));

        processor.process(event);
        String firstProcessedAt = repository.find(orderId).orElseThrow().get("processedAt").s();

        processor.process(event); // simula redelivery do SQS

        String secondProcessedAt = repository.find(orderId).orElseThrow().get("processedAt").s();
        assertThat(secondProcessedAt).isEqualTo(firstProcessedAt);
        assertThat(receipts.exists(orderId)).isTrue();
    }

    private String json(OrderEvent event) throws Exception {
        return mapper.writeValueAsString(event);
    }
}
