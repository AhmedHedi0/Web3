package com.Ahmed.web3_service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.web3j.crypto.Keys;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Runs against PostgreSQL: case-insensitive matching happens in the generated SQL, which a mocked repository skips.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WalletRegistrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @MockBean
    private TurnstileVerifier turnstile;

    @BeforeEach
    void acceptEveryToken() throws IOException {
        when(turnstile.verify(any())).thenReturn(true);
    }

    @Test
    void walletIsStoredInChecksumForm() throws Exception {
        String lowercase = randomWallet();

        register(lowercase).andExpect(status().isOk())
                .andExpect(jsonPath("$.walletAddress", is(Keys.toChecksumAddress(lowercase))));
    }

    @Test
    void walletStoredInAnotherLetterCaseIsAlreadyRegistered() throws Exception {
        String lowercase = randomWallet();
        var legacy = new User();
        legacy.setEmail("legacy@example.invalid");
        legacy.setWalletAddress(lowercase);
        legacy = userRepository.saveAndFlush(legacy);

        register(Keys.toChecksumAddress(lowercase)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.id", is(legacy.getId().intValue())));
    }

    @Test
    void walletStoredInSeveralLetterCasesResolvesToTheFirstUser() throws Exception {
        String lowercase = randomWallet();
        var first = new User();
        first.setEmail("first@example.invalid");
        first.setWalletAddress(Keys.toChecksumAddress(lowercase));
        first = userRepository.saveAndFlush(first);
        var second = new User();
        second.setEmail("second@example.invalid");
        second.setWalletAddress(lowercase);
        userRepository.saveAndFlush(second);

        register(lowercase).andExpect(status().isConflict())
                .andExpect(jsonPath("$.id", is(first.getId().intValue())));
    }

    private ResultActions register(String wallet) throws Exception {
        return mockMvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"t\",\"email\":\"t@example.invalid\",\"walletAddress\":\"" + wallet + "\",\"turnstileToken\":\"t\"}"));
    }

    private static String randomWallet() {
        var bytes = new byte[20];
        new SecureRandom().nextBytes(bytes);
        return "0x" + HexFormat.of().formatHex(bytes);
    }
}
