package com.example.poc.order;

import java.math.BigDecimal;

/** Evento publicado na fila orders-queue. */
public record OrderEvent(String orderId, String customer, BigDecimal amount) {
}
