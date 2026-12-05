package com.Ahmed.web3_service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class TurnstileVerifierTest {
    private final AtomicReference<String> reply = new AtomicReference<>("{\"success\":true}");
    private final AtomicInteger replyStatus = new AtomicInteger(200);
    private final AtomicReference<String> receivedForm = new AtomicReference<>();
    private final AtomicReference<String> receivedContentType = new AtomicReference<>();
    private HttpServer siteverify;
    private TurnstileVerifier verifier;

    @BeforeEach
    void startFakeSiteverify() throws IOException {
        siteverify = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        siteverify.createContext("/siteverify", exchange -> {
            receivedContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            receivedForm.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = reply.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(replyStatus.get(), body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        siteverify.start();
        verifier = new TurnstileVerifier("secret&key",
                "http://127.0.0.1:" + siteverify.getAddress().getPort() + "/siteverify");
    }

    @AfterEach
    void stopFakeSiteverify() {
        siteverify.stop(0);
    }

    @Test
    void requestCarriesTheSecretAndTheToken() throws IOException {
        verifier.verify("token=1");

        Map<String, String> form = Arrays.stream(receivedForm.get().split("&"))
                .map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(pair -> pair[0], pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
        assertEquals(Map.of("secret", "secret&key", "response", "token=1"), form);
        assertEquals("application/x-www-form-urlencoded", receivedContentType.get());
    }

    @Test
    void acceptedTokenIsValid() throws IOException {
        assertTrue(verifier.verify("token"));
    }

    @Test
    void rejectedTokenIsInvalid() throws IOException {
        reply.set("{\"success\":false,\"error-codes\":[\"timeout-or-duplicate\"]}");

        assertFalse(verifier.verify("token"));
    }

    @Test
    void rejectedSecretIsAnOutageNotAFailedChallenge() {
        reply.set("{\"success\":false,\"error-codes\":[\"invalid-input-secret\"]}");

        var exception = assertThrows(IOException.class, () -> verifier.verify("token"));
        assertTrue(exception.getMessage().contains("invalid-input-secret"));
    }

    @Test
    void cloudflareInternalErrorIsAnOutageNotAFailedChallenge() {
        reply.set("{\"success\":false,\"error-codes\":[\"internal-error\"]}");

        var exception = assertThrows(IOException.class, () -> verifier.verify("token"));
        assertTrue(exception.getMessage().contains("internal-error"));
    }

    @Test
    void serverErrorIsAnOutage() {
        replyStatus.set(500);
        reply.set("internal error");

        var exception = assertThrows(IOException.class, () -> verifier.verify("token"));
        assertEquals("Turnstile siteverify returned HTTP 500", exception.getMessage());
    }
}
