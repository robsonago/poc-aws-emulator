package com.example.poc.order;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import software.amazon.awssdk.services.sqs.SqsClient;

/** API para demonstração manual: publica o pedido na fila e consulta o resultado. */
@RestController
@RequestMapping("/orders")
public class OrderController {

    public record CreateOrder(String customer, BigDecimal amount) {
    }

    private final SqsClient sqs;
    private final QueueUrlProvider queueUrl;
    private final OrderRepository repository;
    private final ReceiptStore receipts;
    private final ObjectMapper mapper;

    public OrderController(SqsClient sqs, QueueUrlProvider queueUrl, OrderRepository repository,
                           ReceiptStore receipts, ObjectMapper mapper) {
        this.sqs = sqs;
        this.queueUrl = queueUrl;
        this.repository = repository;
        this.receipts = receipts;
        this.mapper = mapper;
    }

    @PostMapping
    public ResponseEntity<Map<String, String>> create(@RequestBody CreateOrder request) throws JsonProcessingException {
        String orderId = UUID.randomUUID().toString();
        String body = mapper.writeValueAsString(new OrderEvent(orderId, request.customer(), request.amount()));
        sqs.sendMessage(r -> r.queueUrl(queueUrl.get()).messageBody(body));
        return ResponseEntity.accepted().body(Map.of("orderId", orderId, "status", "QUEUED"));
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable String orderId) {
        return repository.find(orderId)
                .map(item -> {
                    Map<String, Object> view = new LinkedHashMap<>();
                    view.put("orderId", orderId);
                    view.put("customer", item.get("customer").s());
                    view.put("amount", new BigDecimal(item.get("amount").n()));
                    view.put("processedAt", item.get("processedAt").s());
                    view.put("receipt", receipts.exists(orderId) ? ReceiptStore.keyFor(orderId) : null);
                    return ResponseEntity.ok(view);
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
