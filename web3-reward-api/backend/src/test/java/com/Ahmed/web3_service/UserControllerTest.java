package com.Ahmed.web3_service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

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
            "{\"username\":\"ada\",\"email\":\"ada@example.com\",\"walletAddress\":\"" + WALLET + "\"}";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private UserRepository userRepository;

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
                        .content("{\"id\":3,\"username\":\"ada\",\"email\":\"ada@example.com\",\"walletAddress\":\"" + WALLET + "\"}"))
                .andExpect(status().isOk());

        var saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertNull(saved.getValue().getId());
    }

    @Test
    void invalidWalletIsRejected() throws Exception {
        mockMvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ada\",\"email\":\"ada@example.com\",\"walletAddress\":\"0x12\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("The wallet address is invalid.")));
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
