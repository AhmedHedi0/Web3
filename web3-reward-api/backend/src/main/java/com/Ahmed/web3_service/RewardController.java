package com.Ahmed.web3_service;

import org.springframework.http.ResponseEntity;
import org.springframework.lang.NonNull;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@CrossOrigin(origins = "https://web3-nine-alpha.vercel.app")
@RestController
@RequestMapping("/api/rewards")
public class RewardController {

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
            return ResponseEntity.badRequest().body("Action not completed.");
        }

        return userRepository.findById(userId)
                .map(user -> claimResponse(rewardClaims.createClaim(user)))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/claims/{claimId}")
    public ResponseEntity<?> getClaim(@PathVariable @NonNull Long claimId) {
        return claims.findById(claimId).map(this::claimResponse).orElse(ResponseEntity.notFound().build());
    }

    private ResponseEntity<?> claimResponse(RewardClaim claim) {
        var body = new ClaimResponse(claim.getId(), claim.getStatus(), claim.getTransactionHash());
        return switch (claim.getStatus()) {
            case CONFIRMED -> ResponseEntity.ok(body);
            case FAILED -> ResponseEntity.unprocessableEntity().body(body);
            default -> ResponseEntity.accepted().body(body);
        };
    }

    public record ClaimResponse(Long claimId, RewardClaim.Status status, String transactionHash) {}
}
