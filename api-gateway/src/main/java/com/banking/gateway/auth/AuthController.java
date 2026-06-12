package com.banking.gateway.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
@Slf4j
public class AuthController {

    private final JwtService jwtService;

    // Demo users injected from application.yml (replace with UserDetailsService in prod)
    @Value("${app.users[0].username}")
    private String user0Name;
    @Value("${app.users[0].password}")
    private String user0Pass;
    @Value("${app.users[0].roles}")
    private String user0Role;

    @Value("${app.users[1].username}")
    private String user1Name;
    @Value("${app.users[1].password}")
    private String user1Pass;
    @Value("${app.users[1].roles}")
    private String user1Role;

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request) {
        String username = request.getUsername();
        String password = request.getPassword();

        if (user0Name.equals(username) && user0Pass.equals(password)) {
            return ok(username, user0Role);
        }
        if (user1Name.equals(username) && user1Pass.equals(password)) {
            return ok(username, user1Role);
        }

        log.warn("[Auth] Failed login attempt for username={}", username);
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("error", "invalid-credentials"));
    }

    private ResponseEntity<?> ok(String username, String role) {
        String token = jwtService.issue(username, List.of(role));
        log.info("[Auth] Issued JWT for username={} role={}", username, role);
        return ResponseEntity.ok(Map.of(
                "token", token,
                "username", username,
                "role", role
        ));
    }
}
