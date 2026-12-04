package com.Ahmed.web3_service;

import org.springframework.http.ResponseEntity;
import org.springframework.lang.NonNull;
import org.springframework.dao.DataAccessException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.Map;

@CrossOrigin(origins = "https://web3-nine-alpha.vercel.app")
@RestController
@RequestMapping("/api/rewards")
public class RewardController {
    private static final Logger logger = LoggerFactory.getLogger(RewardController.class);

    private final RewardClaimService rewardClaims;
    private final RewardClaimRepository claims;
    private final UserRepository userRepository;

    public RewardController(RewardClaimService rewardClaims, RewardClaimRepository claims, UserRepository userRepository) {
        this.rewardClaims = rewardClaims;
        this.claims = claims;
        this.userRepository = userRepository;
    }

    @PostMapping("/issue/{userId}")
    public ResponseEntity<?> issueReward(@PathVariable @NonNull Long userId, @RequestBody Map<String, String> payload) {
        if (!"action-completed".equals(payload.get("action"))) {
            return ResponseEntity.badRequest().body(Map.of("message", "Action not completed."));
        }

        return userRepository.findById(userId)
            .<ResponseEntity<?>>map(user -> claimResponse(rewardClaims.createClaim(user)))
                .orElse(ResponseEntity.status(404).body(Map.of("message", "User not found. Please register again.")));
    }

    @GetMapping("/claims/{claimId}")
    public ResponseEntity<?> getClaim(@PathVariable @NonNull Long claimId) {
        return claims.findById(claimId).<ResponseEntity<?>>map(this::claimResponse)
            .orElse(ResponseEntity.status(404).body(Map.of("message", "Reward claim not found.")));
    }

    private ResponseEntity<?> claimResponse(RewardClaim claim) {
        String message = switch (claim.getStatus()) {
            case CONFIRMED -> "Reward confirmed.";
            case PENDING -> "Your reward is queued.";
            case SUBMITTED -> "Waiting for transaction confirmation.";
            case FAILED -> claim.getTransactionHash() == null
                ? "The reward could not be sent to this wallet. No reward was issued."
                : "The reward transaction failed on Sepolia. No reward was issued.";
        };
        var body = new ClaimResponse(claim.getId(), claim.getStatus(), claim.getTransactionHash(), message);
        return switch (claim.getStatus()) {
            case CONFIRMED -> ResponseEntity.ok(body);
            case FAILED -> ResponseEntity.unprocessableEntity().body(body);
            default -> ResponseEntity.accepted().body(body);
        };
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<?> invalidRequest() {
        return ResponseEntity.badRequest().body(Map.of("message", "Invalid request. Check your details and try again."));
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<?> databaseUnavailable(DataAccessException exception) {
        logger.error("Unable to access reward records", exception);
        return ResponseEntity.status(503).body(Map.of("message",
                "Reward records are temporarily unavailable. Please try again shortly."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> unexpectedError(Exception exception) {
        logger.error("Unable to process reward request", exception);
        return ResponseEntity.internalServerError().body(Map.of("message",
                "Unable to process your reward request. Please try again shortly."));
    }

    public record ClaimResponse(Long claimId, RewardClaim.Status status, String transactionHash, String message) {}
}
