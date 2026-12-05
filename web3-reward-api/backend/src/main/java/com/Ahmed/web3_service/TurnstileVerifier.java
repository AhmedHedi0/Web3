package com.Ahmed.web3_service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Checks Cloudflare Turnstile tokens with Cloudflare's siteverify API. */
@Service
public class TurnstileVerifier {
    private static final Logger logger = LoggerFactory.getLogger(TurnstileVerifier.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    // Our misconfiguration, a malformed request or a fault at Cloudflare: none of them is the visitor failing the check.
    private static final Set<String> SERVER_SIDE_ERRORS =
            Set.of("missing-input-secret", "invalid-input-secret", "bad-request", "internal-error");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper json = new ObjectMapper();
    private final String secretKey;
    private final URI verifyUrl;

    public TurnstileVerifier(
            @Value("${turnstile.secret-key}") String secretKey,
            @Value("${turnstile.verify-url}") String verifyUrl
    ) {
        this.secretKey = secretKey;
        this.verifyUrl = URI.create(verifyUrl);
    }

    /**
     * Returns whether Cloudflare accepts the token. Each token can be verified once.
     *
     * @throws IOException if Cloudflare cannot be reached, answers with an HTTP error, or reports a server-side error
     */
    public boolean verify(String token) throws IOException {
        String form = "secret=" + URLEncoder.encode(secretKey, StandardCharsets.UTF_8)
                + "&response=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
        var request = HttpRequest.newBuilder(verifyUrl)
                .timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while verifying a Turnstile token", exception);
        }
        if (response.statusCode() != 200) {
            throw new IOException("Turnstile siteverify returned HTTP " + response.statusCode());
        }

        JsonNode result = json.readTree(response.body());
        if (result.path("success").asBoolean(false)) {
            return true;
        }
        List<String> errorCodes = new ArrayList<>();
        result.path("error-codes").forEach(code -> errorCodes.add(code.asText()));
        if (errorCodes.stream().anyMatch(SERVER_SIDE_ERRORS::contains)) {
            throw new IOException("Turnstile siteverify reported a server-side error: " + errorCodes);
        }
        logger.info("Turnstile token rejected: {}", errorCodes);
        return false;
    }
}
