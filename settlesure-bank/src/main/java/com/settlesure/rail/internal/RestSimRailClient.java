package com.settlesure.rail.internal;

import com.settlesure.rail.api.RailDispatchResult;
import com.settlesure.rail.api.RailDispatchResult.Classification;
import com.settlesure.rail.api.SimRailClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;

@Component
public class RestSimRailClient implements SimRailClient {

    private final RestClient restClient;

    public RestSimRailClient(@Value("${settlesure.simrail.base-url:http://localhost:8081}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    @Override
    public RailDispatchResult sendPayment(
            String railCorrelationKey, long amountMinor, String currency, String destinationRef) {
        try {
            return restClient.post()
                    .uri("/simrail/v1/payments")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "railCorrelationKey", railCorrelationKey,
                            "amountMinor", amountMinor,
                            "currency", currency,
                            "destinationRef", destinationRef
                    ))
                    .exchange((req, res) -> mapHttpResponse(res.getStatusCode(), res.bodyTo(String.class)));
        } catch (ResourceAccessException timeoutOrNet) {
            return new RailDispatchResult(Classification.TIMEOUT, null, "{\"error\":\"network_timeout\"}");
        }
    }

    @Override
    public RailDispatchResult queryStatus(String railCorrelationKey) {
        try {
            return restClient.get()
                    .uri("/simrail/v1/payments/{key}", railCorrelationKey)
                    .exchange((req, res) -> mapHttpResponse(res.getStatusCode(), res.bodyTo(String.class)));
        } catch (ResourceAccessException timeoutOrNet) {
            return new RailDispatchResult(Classification.TIMEOUT, null, "{\"error\":\"poll_timeout\"}");
        }
    }

    private RailDispatchResult mapHttpResponse(HttpStatusCode status, String body) {
        String safeBody = body == null ? "{}" : body;
        if (status.value() == 404) {
            return new RailDispatchResult(Classification.NOT_FOUND, null, safeBody);
        }
        if (status.value() == 503) {
            return new RailDispatchResult(Classification.RETRYABLE_UNAVAILABLE, null, safeBody);
        }
        if (status.value() == 504 || status.is5xxServerError()) {
            return new RailDispatchResult(Classification.TIMEOUT, null, safeBody);
        }
        if (safeBody.contains("\"SUCCEEDED\"")) {
            return new RailDispatchResult(Classification.SUCCEEDED, extractRef(safeBody), safeBody);
        }
        if (safeBody.contains("\"FAILED\"")) {
            return new RailDispatchResult(Classification.FAILED, extractRef(safeBody), safeBody);
        }
        return new RailDispatchResult(Classification.PENDING, extractRef(safeBody), safeBody);
    }

    private String extractRef(String json) {
        int idx = json.indexOf("\"externalRef\":\"");
        if (idx < 0) return null;
        int start = idx + "\"externalRef\":\"".length();
        int end = json.indexOf('"', start);
        return end > start ? json.substring(start, end) : null;
    }
}
