package com.Ahmed.web3_service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
@EnableScheduling
public class RewardClaimService {
    private static final Logger logger = LoggerFactory.getLogger(RewardClaimService.class);
    private static final Duration STUCK_AFTER = Duration.ofMinutes(10);
    private final RewardClaimRepository claims;
    private final TokenRewardService tokens;
    private final TransactionTemplate transactions;

    public RewardClaimService(RewardClaimRepository claims, TokenRewardService tokens,
                              PlatformTransactionManager transactionManager) {
        this.claims = claims;
        this.tokens = tokens;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public RewardClaim createClaim(User user) {
        try {
            return transactions.execute(transaction -> claims.findByUserId(user.getId()).orElseGet(() -> {
                var claim = new RewardClaim();
                claim.setUserId(user.getId());
                claim.setWalletAddress(user.getWalletAddress());
                return claims.saveAndFlush(claim);
            }));
        } catch (DataIntegrityViolationException exception) {
            return claims.findByUserId(user.getId()).orElseThrow(() -> exception);
        }
    }

    @Scheduled(fixedDelay = 5000)
    public void processNextClaim() {
        transactions.executeWithoutResult(transaction -> claims.findFirstByStatusInOrderByIdAsc(
                List.of(RewardClaim.Status.PENDING, RewardClaim.Status.SUBMITTED)).ifPresent(claim -> {
            try {
                if (claim.getStatus() == RewardClaim.Status.PENDING) {
                    var signed = tokens.prepareReward(claim.getWalletAddress(), BigInteger.TEN.pow(18));
                    claim.setRawTransaction(signed.rawTransaction());
                    claim.setTransactionHash(signed.transactionHash());
                    claim.setSubmittedAt(Instant.now());
                    claim.setStatus(RewardClaim.Status.SUBMITTED);
                } else {
                    var receipt = tokens.getReceipt(claim.getTransactionHash());
                    if (receipt.isPresent()) {
                        claim.setStatus(receipt.get().isStatusOK()
                                ? RewardClaim.Status.CONFIRMED : RewardClaim.Status.FAILED);
                        claim.setRawTransaction(null);
                    } else {
                        // Claims submitted before submittedAt existed have no timestamp.
                        var waiting = claim.getSubmittedAt() == null
                                ? Duration.ZERO : Duration.between(claim.getSubmittedAt(), Instant.now());
                        if (waiting.compareTo(STUCK_AFTER) > 0) {
                            logger.warn("Reward claim {} has no receipt {} minutes after signing and blocks later claims",
                                    claim.getId(), waiting.toMinutes());
                        }
                        tokens.broadcastReward(claim.getRawTransaction());
                    }
                }
            } catch (TokenRewardService.RewardRejectedException exception) {
                logger.warn("Reward claim {} failed before submission: {}", claim.getId(), exception.getMessage());
                claim.setStatus(RewardClaim.Status.FAILED);
            } catch (IOException exception) {
                logger.warn("Reward claim {} remains unresolved: {}", claim.getId(), exception.getMessage());
            }
        }));
    }
}