package com.example.poc.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.function.Consumer;

import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.client.config.SdkAdvancedClientOption;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Clientes AWS apontando para o AWS Emulator.
 *
 * <ul>
 *   <li>Credenciais: cadeia padrão do SDK, que lê AWS_SHARED_CREDENTIALS_FILE gerado pelo emulador.</li>
 *   <li>TLS: o emulador usa um CA próprio (ca.pem). Confiamos nele só nos clientes AWS,
 *       sem mexer no truststore global da JVM.</li>
 * </ul>
 */
@Configuration
public class AwsClientsConfig {

    private static final Logger log = LoggerFactory.getLogger(AwsClientsConfig.class);

    private final AwsProperties props;

    public AwsClientsConfig(AwsProperties props) {
        if (!props.hasEndpoint() || !props.endpoint().startsWith("https://127.0.0.1:")) {
            // POC local: recusa subir apontando para uma conta AWS real.
            throw new IllegalStateException(
                    "app.aws.endpoint deve apontar para o AWS Emulator local (https://127.0.0.1:<porta>). "
                            + "Rode './poc.sh up' e 'source .env.emulator'.");
        }
        this.props = props;
        log.info("Clientes AWS apontando para o emulador em {}", props.endpoint());
    }

    @Bean
    SdkHttpClient awsHttpClient() {
        ApacheHttpClient.Builder builder = ApacheHttpClient.builder();
        if (props.hasCaBundle()) {
            TrustManager[] trustManagers = trustManagersFrom(Path.of(props.caBundle()));
            builder.tlsTrustManagersProvider(() -> trustManagers);
        }
        return builder.build();
    }

    @Bean
    SqsClient sqsClient(SdkHttpClient http) {
        return SqsClient.builder()
                .httpClient(http)
                .region(Region.of(props.region()))
                .endpointOverride(URI.create(props.endpoint()))
                .overrideConfiguration(emulatorOverrides())
                .build();
    }

    @Bean
    DynamoDbClient dynamoDbClient(SdkHttpClient http) {
        return DynamoDbClient.builder()
                .httpClient(http)
                .region(Region.of(props.region()))
                .endpointOverride(URI.create(props.endpoint()))
                .overrideConfiguration(emulatorOverrides())
                .build();
    }

    @Bean
    S3Client s3Client(SdkHttpClient http) {
        return S3Client.builder()
                .httpClient(http)
                .region(Region.of(props.region()))
                .endpointOverride(URI.create(props.endpoint()))
                .forcePathStyle(true) // bucket no path, como o emulador espera
                .overrideConfiguration(emulatorOverrides())
                .build();
    }

    /** Equivalente a AWS_DISABLE_HOST_PREFIX_INJECTION=true, aplicado só aqui. */
    private static Consumer<ClientOverrideConfiguration.Builder> emulatorOverrides() {
        return c -> c.putAdvancedOption(SdkAdvancedClientOption.DISABLE_HOST_PREFIX_INJECTION, true);
    }

    /** Carrega o ca.pem do emulador em um truststore em memória. */
    static TrustManager[] trustManagersFrom(Path pem) {
        try (InputStream in = Files.newInputStream(pem)) {
            KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
            trustStore.load(null, null);
            int i = 0;
            for (Certificate cert : CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                trustStore.setCertificateEntry("aws-emulator-" + i++, cert);
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(trustStore);
            return tmf.getTrustManagers();
        } catch (IOException e) {
            throw new UncheckedIOException("Não foi possível ler o CA do emulador: " + pem, e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("CA do emulador inválido: " + pem, e);
        }
    }
}
