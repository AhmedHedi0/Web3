package com.Ahmed.web3_service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.util.Optional;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(UserController.class)
class UserControllerTest {
    private static final String WALLET = "0x1234567890123456789012345678901234567890";
    private static final String REGISTRATION =
            "{\"username\":\"ada\",\"email\":\"ada@example.com\",\"walletAddress\":\"" + WALLET + "\",\"turnstileToken\":\"token-ok\"}";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private UserRepository userRepository;

    @MockBean
    private TurnstileVerifier turnstile;

    @BeforeEach
    void acceptTheTestToken() throws IOException {
        when(turnstile.verify("token-ok")).thenReturn(true);
    }

    @Test
    void newUserReceivesIdAndWalletButNoEmail() throws Exception {
        when(userRepository.findFirstByWalletAddressIgnoreCaseOrderByIdAsc(WALLET)).thenReturn(Optional.empty());
        when(userRepository.save(any())).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(5L);
            return saved;
        });

        mockMvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON).content(REGISTRATION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(5)))
                .andExpect(jsonPath("$.walletAddress", is(WALLET)))
                .andExpect(jsonPath("$.email").doesNotExist());
    }

    @Test
    void existingWalletReturnsConflictWithoutTheStoredEmail() throws Exception {
        var existing = new User();
        existing.setId(3L);
        existing.setEmail("someone-else@example.com");
        existing.setWalletAddress(WALLET);
        when(userRepository.findFirstByWalletAddressIgnoreCaseOrderByIdAsc(WALLET)).thenReturn(Optional.of(existing));

        mockMvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON).content(REGISTRATION))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.id", is(3)))
                .andExpect(jsonPath("$.email").doesNotExist());
        verify(userRepository, never()).save(any());
    }

    @Test
    void clientSuppliedIdIsNotSaved() throws Exception {
        when(userRepository.findFirstByWalletAddressIgnoreCaseOrderByIdAsc(WALLET)).thenReturn(Optional.empty());
        when(userRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        mockMvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":3,\"username\":\"ada\",\"email\":\"ada@example.com\",\"walletAddress\":\"" + WALLET + "\",\"turnstileToken\":\"token-ok\"}"))
                .andExpect(status().isOk());

        var saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertNull(saved.getValue().getId());
    }

    @Test
    void invalidWalletIsRejectedWithoutSpendingTheToken() throws Exception {
        mockMvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ada\",\"email\":\"ada@example.com\",\"walletAddress\":\"0x12\",\"turnstileToken\":\"token-ok\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("The wallet address is invalid.")));
        verifyNoInteractions(userRepository, turnstile);
    }

    @Test
    void missingTokenIsForbiddenWithoutAskingCloudflare() throws Exception {
        mockMvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ada\",\"email\":\"ada@example.com\",\"walletAddress\":\"" + WALLET + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message", is("Please complete the verification check.")));
        verifyNoInteractions(userRepository, turnstile);
    }

    @Test
    void rejectedTokenIsForbidden() throws Exception {
        when(turnstile.verify("token-ok")).thenReturn(false);

        mockMvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON).content(REGISTRATION))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message", is("The verification check failed. Please try again.")));
        verifyNoInteractions(userRepository);
    }

    @Test
    void verificationOutageIsServiceUnavailable() throws Exception {
        when(turnstile.verify("token-ok")).thenThrow(new IOException("siteverify unreachable"));

        mockMvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON).content(REGISTRATION))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message", is("The verification check is temporarily unavailable. Please try again shortly.")));
        verifyNoInteractions(userRepository);
    }

    @Test
    void userRecordsCannotBeListedReadOrUpdated() throws Exception {
        mockMvc.perform(get("/api/users")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/users/3")).andExpect(status().isNotFound());
        mockMvc.perform(put("/api/users/3").contentType(MediaType.APPLICATION_JSON).content(REGISTRATION))
                .andExpect(status().isNotFound());
        verifyNoInteractions(userRepository);
    }
}
