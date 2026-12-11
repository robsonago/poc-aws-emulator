package com.example.poc.order;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Regra de negócio: grava o pedido no DynamoDB e o comprovante no S3.
 * Idempotente: reprocessar a mesma mensagem não duplica nada e
 * recupera um comprovante que tenha falhado numa tentativa anterior.
 */
@Service
public class OrderProcessor {

    private static final Logger log = LoggerFactory.getLogger(OrderProcessor.class);

    private final OrderRepository repository;
    private final ReceiptStore receipts;
    private final Clock clock;

    public OrderProcessor(OrderRepository repository, ReceiptStore receipts) {
        this.repository = repository;
        this.receipts = receipts;
        this.clock = Clock.systemUTC();
    }

    public void process(OrderEvent event) {
        Instant now = Instant.now(clock);
        boolean created = repository.saveIfAbsent(event, now);
        if (!created) {
            log.info("Pedido {} já processado; ignorando duplicata", event.orderId());
        }
        if (created || !receipts.exists(event.orderId())) {
            receipts.put(event, now);
        }
        if (created) {
            log.info("Pedido {} processado (cliente={}, valor={})",
                    event.orderId(), event.customer(), event.amount());
        }
    }
}
