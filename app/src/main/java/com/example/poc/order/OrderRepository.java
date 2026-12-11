package com.example.poc.order;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.example.poc.config.ResourceProperties;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;

@Repository
public class OrderRepository {

    private final DynamoDbClient dynamo;
    private final String table;

    public OrderRepository(DynamoDbClient dynamo, ResourceProperties resources) {
        this.dynamo = dynamo;
        this.table = resources.tableName();
    }

    /**
     * Grava o pedido só se ainda não existir (escrita condicional).
     *
     * @return true se gravou; false se o pedido já tinha sido processado (mensagem duplicada).
     */
    public boolean saveIfAbsent(OrderEvent event, Instant processedAt) {
        try {
            dynamo.putItem(r -> r.tableName(table)
                    .item(Map.of(
                            "orderId", AttributeValue.fromS(event.orderId()),
                            "customer", AttributeValue.fromS(event.customer()),
                            "amount", AttributeValue.fromN(event.amount().toPlainString()),
                            "processedAt", AttributeValue.fromS(processedAt.toString())))
                    .conditionExpression("attribute_not_exists(orderId)"));
            return true;
        } catch (ConditionalCheckFailedException duplicate) {
            return false;
        }
    }

    public Optional<Map<String, AttributeValue>> find(String orderId) {
        GetItemResponse response = dynamo.getItem(r -> r.tableName(table)
                .key(Map.of("orderId", AttributeValue.fromS(orderId)))
                .consistentRead(true));
        return response.hasItem() && !response.item().isEmpty()
                ? Optional.of(response.item())
                : Optional.empty();
    }
}
