package com.Ahmed.web3_service;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.web3j.crypto.Keys;
import org.web3j.crypto.WalletUtils;

import java.util.Map;

@CrossOrigin(origins = "https://web3-nine-alpha.vercel.app")
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserRepository userRepository;

    public UserController(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    // A record, not the User entity: a client-supplied id must never reach save() and overwrite another user.
    public record RegistrationRequest(String username, String email, String walletAddress) {}

    // Never includes the email: the API has no authentication, and recipient wallets are public on-chain.
    public record RegisteredUser(Long id, String walletAddress) {
        static RegisteredUser of(User user) {
            return new RegisteredUser(user.getId(), user.getWalletAddress());
        }
    }

    @PostMapping("/register")
    public ResponseEntity<?> registerUser(@RequestBody RegistrationRequest request) {
        if (request.walletAddress() == null || request.walletAddress().isEmpty()
                || request.email() == null || request.email().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Email and wallet address are required."));
        }
        if (!WalletUtils.isValidAddress(request.walletAddress())) {
            return ResponseEntity.badRequest().body(Map.of("message", "The wallet address is invalid."));
        }
        // Addresses are case-insensitive; one stored form stops the same wallet registering twice.
        String walletAddress = Keys.toChecksumAddress(request.walletAddress());

        return userRepository.findFirstByWalletAddressIgnoreCaseOrderByIdAsc(walletAddress)
                .map(existingUser -> ResponseEntity.status(HttpStatus.CONFLICT).body(RegisteredUser.of(existingUser)))
                .orElseGet(() -> {
                    var user = new User();
                    user.setUsername(request.username());
                    user.setEmail(request.email());
                    user.setWalletAddress(walletAddress);
                    return ResponseEntity.ok(RegisteredUser.of(userRepository.save(user)));
                });
    }
}