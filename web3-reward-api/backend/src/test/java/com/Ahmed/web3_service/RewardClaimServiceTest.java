package com.Ahmed.web3_service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.io.IOException;
import java.math.BigInteger;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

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
        verify(tokens, never()).broadcastReward(any());
        verify(transactionManager).commit(any());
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
        when(tokens.prepareReward(any(), any())).thenThrow(new IllegalArgumentException("invalid wallet"));

        service.processNextClaim();

        assertEquals(RewardClaim.Status.FAILED, claim.getStatus());
        verify(tokens, never()).broadcastReward(any());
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