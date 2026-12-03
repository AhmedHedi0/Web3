package com.Ahmed.web3_service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.MockMvc;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(RewardController.class)
class RewardControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private RewardClaimService rewardClaims;

    @MockBean
    private RewardClaimRepository claims;

    @MockBean
    private UserRepository userRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private User user;
    private Map<String, String> rewardPayload;

    private static final String TEST_WALLET_ADDRESS = "0x1234567890123456789012345678901234567890";

    @BeforeEach
    void setUp() {
        user = new User();
        user.setId(1L);
        user.setUsername("testuser");
        user.setEmail("test@example.com");
        user.setWalletAddress(TEST_WALLET_ADDRESS);

        rewardPayload = Map.of("action", "action-completed");
    }

    @Test
    @DisplayName("Should return success only for a confirmed reward")
    void issueReward_Success() throws Exception {
        String txHash = "0xabc123";
        var claim = new RewardClaim();
        claim.setId(2L);
        claim.setStatus(RewardClaim.Status.CONFIRMED);
        claim.setTransactionHash(txHash);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(rewardClaims.createClaim(user)).thenReturn(claim);

        mockMvc.perform(post("/api/rewards/issue/{userId}", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(rewardPayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CONFIRMED")))
                .andExpect(jsonPath("$.transactionHash", is(txHash)));
    }

    @Test
    @DisplayName("Should return bad request when action is not completed")
    void issueReward_ActionNotCompleted() throws Exception {
        Map<String, String> payload = Map.of("action", "action-not-completed");

        mockMvc.perform(post("/api/rewards/issue/{userId}", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("Action not completed.")));
    }

    @Test
    @DisplayName("Should return not found when user does not exist for reward issuance")
    void issueReward_UserNotFound() throws Exception {
        when(userRepository.findById(1L)).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/rewards/issue/{userId}", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(rewardPayload)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message", is("User not found. Please register again.")));
    }

    @Test
    @DisplayName("Should not report a failed reward as successful")
    void issueReward_TokenIssuanceFails() throws Exception {
        var claim = new RewardClaim();
        claim.setId(2L);
        claim.setStatus(RewardClaim.Status.FAILED);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(rewardClaims.createClaim(user)).thenReturn(claim);

        mockMvc.perform(post("/api/rewards/issue/{userId}", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(rewardPayload)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status", is("FAILED")));
    }

    @Test
    void issueReward_Pending() throws Exception {
        var claim = new RewardClaim();
        claim.setId(2L);
        claim.setRawTransaction("signed-transaction");
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(rewardClaims.createClaim(user)).thenReturn(claim);

        mockMvc.perform(post("/api/rewards/issue/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(rewardPayload)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.claimId", is(2)))
                .andExpect(jsonPath("$.status", is("PENDING")))
                .andExpect(jsonPath("$.rawTransaction").doesNotExist());
    }

    @Test
    void getClaim_Submitted() throws Exception {
        var claim = new RewardClaim();
        claim.setId(2L);
        claim.setStatus(RewardClaim.Status.SUBMITTED);
        when(claims.findById(2L)).thenReturn(Optional.of(claim));

        mockMvc.perform(get("/api/rewards/claims/2"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status", is("SUBMITTED")));
    }

    @Test
    void databaseFailureReturnsReadableMessage() throws Exception {
        when(userRepository.findById(1L)).thenThrow(new DataAccessResourceFailureException("internal connection details"));

        mockMvc.perform(post("/api/rewards/issue/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(rewardPayload)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message", is("Reward records are temporarily unavailable. Please try again shortly.")));
    }

    @Test
    void unexpectedFailureDoesNotExposeExceptionDetails() throws Exception {
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(rewardClaims.createClaim(user)).thenThrow(new IllegalStateException("internal signing details"));

        mockMvc.perform(post("/api/rewards/issue/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(rewardPayload)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message", is("Unable to process your reward request. Please try again shortly.")));
    }

    @Test
    void invalidJsonReturnsReadableMessage() throws Exception {
        mockMvc.perform(post("/api/rewards/issue/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("Invalid request. Check your details and try again.")));
    }
}
