package com.Ahmed.web3_service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.SignedRawTransaction;
import org.web3j.crypto.TransactionDecoder;
import org.web3j.crypto.transaction.type.Transaction1559;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TokenRewardServiceTest {
    private static final String ISSUER_KEY = "1";
    private static final String CONTRACT = "0x399c740a16f7e8dfe4ad4be006e1ea2a479d0dfb";
    private static final String RECIPIENT = "0x1234567890123456789012345678901234567890";
    private static final BigInteger GWEI = BigInteger.TEN.pow(9);

    private final Map<String, Object> results = new HashMap<>();
    private final Map<String, String> errors = new HashMap<>();
    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer rpc;
    private TokenRewardService service;

    @BeforeEach
    void startFakeRpc() throws IOException {
        var json = new ObjectMapper();
        rpc = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        rpc.createContext("/", exchange -> {
            requests.incrementAndGet();
            String method = json.readTree(exchange.getRequestBody()).get("method").asText();
            Map<String, Object> reply = errors.containsKey(method)
                    ? Map.of("jsonrpc", "2.0", "id", 1, "error", Map.of("code", 3, "message", errors.get(method)))
                    : Map.of("jsonrpc", "2.0", "id", 1, "result", results.get(method));
            byte[] body = json.writeValueAsBytes(reply);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        rpc.start();
        results.put("eth_getTransactionCount", "0x7");
        results.put("eth_estimateGas", "0x186a0"); // 100,000 gas
        results.put("eth_getBlockByNumber", Map.of("number", "0x1", "baseFeePerGas", "0x3b9aca00", "transactions", List.of())); // 1 gwei
        results.put("eth_maxPriorityFeePerGas", "0x77359400"); // 2 gwei
        service = new TokenRewardService("http://127.0.0.1:" + rpc.getAddress().getPort(), ISSUER_KEY, CONTRACT);
    }

    @AfterEach
    void stopFakeRpc() {
        rpc.stop(0);
    }

    @Test
    void rewardIsSignedAsSepoliaEip1559TransactionWithEstimatedGasAndNetworkFees() throws Exception {
        var signed = service.prepareReward(RECIPIENT, BigInteger.TEN.pow(18));

        var decoded = (SignedRawTransaction) TransactionDecoder.decode(signed.rawTransaction());
        var fees = (Transaction1559) decoded.getTransaction();
        assertEquals(11155111L, fees.getChainId());
        assertEquals(Credentials.create(ISSUER_KEY).getAddress(), decoded.getFrom());
        assertEquals(CONTRACT, decoded.getTo());
        assertEquals(BigInteger.valueOf(7), decoded.getNonce());
        assertEquals(BigInteger.valueOf(120_000), decoded.getGasLimit()); // estimate + 20%
        assertEquals(GWEI.multiply(BigInteger.TWO), fees.getMaxPriorityFeePerGas());
        assertEquals(GWEI.multiply(BigInteger.valueOf(4)), fees.getMaxFeePerGas()); // 2 x 1 gwei base fee + 2 gwei tip
    }

    @Test
    void rewardThatWouldRevertIsRejected() {
        errors.put("eth_estimateGas", "execution reverted: ERC20InsufficientBalance");

        assertThrows(TokenRewardService.RewardRejectedException.class,
                () -> service.prepareReward(RECIPIENT, BigInteger.TEN.pow(18)));
    }

    @Test
    void estimationOutageIsRetriable() {
        errors.put("eth_estimateGas", "upstream connect error");

        var exception = assertThrows(IOException.class, () -> service.prepareReward(RECIPIENT, BigInteger.TEN.pow(18)));
        assertEquals("upstream connect error", exception.getMessage());
    }

    @Test
    void invalidWalletIsRejectedWithoutRpcCalls() {
        assertThrows(TokenRewardService.RewardRejectedException.class,
                () -> service.prepareReward("not-a-wallet", BigInteger.TEN.pow(18)));
        assertEquals(0, requests.get());
    }
}
