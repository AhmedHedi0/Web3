package com.Ahmed.web3_service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import com.sun.net.httpserver.HttpServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class RewardClaimServiceTest {
    private RewardClaimRepository claims;
    private TokenRewardService tokens;
    private PlatformTransactionManager transactionManager;
    private RewardClaimService service;
    private RewardClaim claim;

    @BeforeEach
    void setUp() {
        claims = mock(RewardClaimRepository.class);
        tokens = mock(TokenRewardService.class);
        transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new RewardClaimService(claims, tokens, transactionManager);
        claim = new RewardClaim();
        claim.setId(1L);
        claim.setUserId(2L);
        claim.setWalletAddress("0x1234567890123456789012345678901234567890");
        when(claims.findFirstByStatusInOrderByIdAsc(any())).thenReturn(Optional.of(claim));
    }

    @Test
    void repeatedRequestReturnsExistingClaim() {
        var user = new User();
        user.setId(2L);
        when(claims.findByUserId(2L)).thenReturn(Optional.of(claim));

        assertSame(claim, service.createClaim(user));
        verify(claims, never()).saveAndFlush(any());
        verifyNoInteractions(tokens);
    }

    @Test
    void newClaimIsPersistedWithoutIssuingTokens() {
        var user = new User();
        user.setId(2L);
        user.setWalletAddress(claim.getWalletAddress());
        when(claims.findByUserId(2L)).thenReturn(Optional.empty());
        when(claims.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var created = service.createClaim(user);

        assertEquals(RewardClaim.Status.PENDING, created.getStatus());
        assertEquals(user.getWalletAddress(), created.getWalletAddress());
        verify(transactionManager).commit(any());
        verifyNoInteractions(tokens);
    }

    @Test
    void signedTransactionIsCommittedBeforeBroadcast() throws Exception {
        when(tokens.prepareReward(claim.getWalletAddress(), BigInteger.TEN.pow(18)))
                .thenReturn(new TokenRewardService.SignedReward("signed", "hash"));

        service.processNextClaim();

        assertEquals(RewardClaim.Status.SUBMITTED, claim.getStatus());
        assertEquals("signed", claim.getRawTransaction());
        assertEquals("hash", claim.getTransactionHash());
        assertNotNull(claim.getSubmittedAt());
        verify(tokens, never()).broadcastReward(any());
        verify(transactionManager).commit(any());
    }

    @Test
    void duplicateBroadcastIsAcceptedButOtherRpcErrorsAreNot() throws Exception {
        var rpcMessage = new AtomicReference<>("already known");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
                byte[] response = new ObjectMapper().writeValueAsBytes(Map.of(
                    "jsonrpc", "2.0", "id", 1,
                    "error", Map.of("code", -32000, "message", rpcMessage.get())));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();
        try {
            var gateway = new TokenRewardService("http://127.0.0.1:" + server.getAddress().getPort(),
                    "1", claim.getWalletAddress());
            assertDoesNotThrow(() -> gateway.broadcastReward("0x1234"));
            rpcMessage.set("insufficient funds");
            var exception = assertThrows(IOException.class, () -> gateway.broadcastReward("0x1234"));
            assertEquals("insufficient funds", exception.getMessage());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retriesBroadcastTheSavedTransaction() throws Exception {
        submittedClaim();
        when(tokens.getReceipt("hash")).thenReturn(Optional.empty());

        service.processNextClaim();
        service.processNextClaim();

        verify(tokens, times(2)).broadcastReward("signed");
        verify(tokens, never()).prepareReward(any(), any());
        assertEquals(RewardClaim.Status.SUBMITTED, claim.getStatus());
    }

    @Test
    void rpcTimeoutDoesNotMarkClaimFailedOrSignAgain() throws Exception {
        submittedClaim();
        when(tokens.getReceipt("hash")).thenReturn(Optional.empty());
        doThrow(new IOException("timeout")).when(tokens).broadcastReward("signed");

        service.processNextClaim();

        assertEquals(RewardClaim.Status.SUBMITTED, claim.getStatus());
        assertEquals("signed", claim.getRawTransaction());
        verify(tokens, never()).prepareReward(any(), any());
    }

    @Test
    void concurrentCreationReturnsTheWinningClaim() {
        var user = new User();
        user.setId(2L);
        user.setWalletAddress(claim.getWalletAddress());
        when(claims.findByUserId(2L)).thenReturn(Optional.empty(), Optional.of(claim));
        when(claims.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate claim"));

        assertSame(claim, service.createClaim(user));
        verify(transactionManager).rollback(any());
        verifyNoInteractions(tokens);
    }

    @Test
    void invalidWalletFailsBeforeBroadcast() throws Exception {
        when(tokens.prepareReward(any(), any())).thenThrow(new TokenRewardService.RewardRejectedException("invalid wallet"));

        service.processNextClaim();

        assertEquals(RewardClaim.Status.FAILED, claim.getStatus());
        verify(tokens, never()).broadcastReward(any());
    }

    @Test
    void unexpectedPreparationErrorLeavesClaimPending() throws Exception {
        when(tokens.prepareReward(any(), any())).thenThrow(new IllegalArgumentException("malformed RPC response"));

        assertThrows(IllegalArgumentException.class, service::processNextClaim);

        assertEquals(RewardClaim.Status.PENDING, claim.getStatus());
        verify(transactionManager).rollback(any());
    }

    @Test
    void claimWithoutReceiptForTenMinutesIsReported(CapturedOutput output) throws Exception {
        submittedClaim();
        claim.setSubmittedAt(Instant.now().minus(Duration.ofMinutes(11)));
        when(tokens.getReceipt("hash")).thenReturn(Optional.empty());

        service.processNextClaim();

        assertTrue(output.getOut().contains("Reward claim 1 has no receipt 11 minutes after signing"));
        verify(tokens).broadcastReward("signed");
    }

    @Test
    void recentlySubmittedClaimIsNotReported(CapturedOutput output) throws Exception {
        submittedClaim();
        claim.setSubmittedAt(Instant.now().minus(Duration.ofMinutes(9)));
        when(tokens.getReceipt("hash")).thenReturn(Optional.empty());

        service.processNextClaim();

        assertFalse(output.getOut().contains("has no receipt"));
        verify(tokens).broadcastReward("signed");
    }

    @Test
    void unexpectedReceiptErrorDoesNotMarkClaimFailed() throws Exception {
        submittedClaim();
        when(tokens.getReceipt("hash")).thenThrow(new IllegalArgumentException("invalid RPC response"));

        assertThrows(IllegalArgumentException.class, service::processNextClaim);

        assertEquals(RewardClaim.Status.SUBMITTED, claim.getStatus());
        verify(transactionManager).rollback(any());
    }

    @Test
    void successfulReceiptConfirmsClaim() throws Exception {
        submittedClaim();
        var receipt = new TransactionReceipt();
        receipt.setStatus("0x1");
        when(tokens.getReceipt("hash")).thenReturn(Optional.of(receipt));

        service.processNextClaim();

        assertEquals(RewardClaim.Status.CONFIRMED, claim.getStatus());
        assertNull(claim.getRawTransaction());
        verify(tokens, never()).broadcastReward(any());
    }

    @Test
    void revertedReceiptFailsClaim() throws Exception {
        submittedClaim();
        var receipt = new TransactionReceipt();
        receipt.setStatus("0x0");
        when(tokens.getReceipt("hash")).thenReturn(Optional.of(receipt));

        service.processNextClaim();

        assertEquals(RewardClaim.Status.FAILED, claim.getStatus());
        assertNull(claim.getRawTransaction());
    }

    private void submittedClaim() {
        claim.setStatus(RewardClaim.Status.SUBMITTED);
        claim.setRawTransaction("signed");
        claim.setTransactionHash("hash");
    }
}