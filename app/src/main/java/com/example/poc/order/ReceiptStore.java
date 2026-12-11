package com.example.poc.order;

import java.time.Instant;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.example.poc.config.ResourceProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** Comprovantes de pedido em JSON no S3. */
@Component
public class ReceiptStore {

    private final S3Client s3;
    private final ObjectMapper mapper;
    private final String bucket;

    public ReceiptStore(S3Client s3, ObjectMapper mapper, ResourceProperties resources) {
        this.s3 = s3;
        this.mapper = mapper;
        this.bucket = resources.bucketName();
    }

    public static String keyFor(String orderId) {
        return "receipts/" + orderId + ".json";
    }

    public void put(OrderEvent event, Instant processedAt) {
        String json;
        try {
            json = mapper.writeValueAsString(Map.of(
                    "orderId", event.orderId(),
                    "customer", event.customer(),
                    "amount", event.amount(),
                    "processedAt", processedAt.toString()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Falha ao serializar comprovante", e);
        }
        s3.putObject(r -> r.bucket(bucket).key(keyFor(event.orderId())).contentType("application/json"),
                RequestBody.fromString(json));
    }

    public boolean exists(String orderId) {
        try {
            s3.headObject(r -> r.bucket(bucket).key(keyFor(orderId)));
            return true;
        } catch (S3Exception e) { // NoSuchKeyException também é S3Exception
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }
}
