package com.berthline.auth.api;

import com.berthline.auth.api.AuthDtos.LoginRequest;
import com.berthline.auth.api.AuthDtos.RegisterRequest;
import com.berthline.auth.api.AuthDtos.TokenResponse;
import com.berthline.auth.api.AuthDtos.UserResponse;
import com.berthline.auth.application.AuthService;
import com.berthline.auth.domain.AuthError;
import com.berthline.shared.config.SecurityProperties;
import com.berthline.shared.error.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The access token is returned in the body (the web app keeps it in memory). The
 * refresh token only travels in an HttpOnly cookie, so page scripts cannot read it.
 */
@Tag(name = "Authentication", description = "Sign-up, sign-in and session renewal")
@SecurityRequirements // public: no bearer token needed
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    static final String COOKIE = "berthline_refresh";
    private static final String COOKIE_PATH = "/api/v1/auth";

    private final AuthService auth;
    private final SecurityProperties properties;

    AuthController(AuthService auth, SecurityProperties properties) {
        this.auth = auth;
        this.properties = properties;
    }

    @Operation(summary = "Register a new account")
    @PostMapping("/register")
    ResponseEntity<TokenResponse> register(@Valid @RequestBody RegisterRequest request) {
        String phone = request.phone() == null || request.phone().isBlank() ? null : request.phone();
        return session(HttpStatus.CREATED,
                auth.register(request.email(), request.password(), request.fullName(), phone));
    }

    @Operation(summary = "Login with email and password")
    @PostMapping("/login")
    ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        return session(HttpStatus.OK, auth.login(request.email(), request.password(), http.getRemoteAddr()));
    }

    @Operation(summary = "Renew the session using the refresh cookie")
    @PostMapping("/refresh")
    ResponseEntity<TokenResponse> refresh(
            @CookieValue(name = COOKIE, required = false) String token,
            @RequestHeader(name = HttpHeaders.ORIGIN, required = false) String origin) {
        checkOrigin(origin);
        if (token == null) {
            throw new ApiException(AuthError.INVALID_REFRESH_TOKEN, "Please sign in again.");
        }
        return session(HttpStatus.OK, auth.refresh(token));
    }

    @Operation(summary = "End the session")
    @PostMapping("/logout")
    ResponseEntity<Void> logout(
            @CookieValue(name = COOKIE, required = false) String token,
            @RequestHeader(name = HttpHeaders.ORIGIN, required = false) String origin) {
        checkOrigin(origin);
        if (token != null) {
            auth.logout(token);
        }
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString())
                .build();
    }

    // Browsers always send Origin on cross-site POSTs; non-browser clients send none.
    private void checkOrigin(String origin) {
        if (origin != null && !properties.allowedOrigins().contains(origin)) {
            throw new ApiException(AuthError.ORIGIN_NOT_ALLOWED, "This request came from an unknown site.");
        }
    }

    private ResponseEntity<TokenResponse> session(HttpStatus status, AuthService.Session session) {
        TokenResponse body = new TokenResponse(session.accessToken(), "Bearer",
                properties.accessTokenTtl().toSeconds(), UserResponse.from(session.user()));
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE,
                        cookie(session.refreshToken(), properties.refreshTokenTtl()).toString())
                .body(body);
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(properties.refreshCookieSecure())
                .sameSite("Strict")
                .path(COOKIE_PATH)
                .maxAge(maxAge)
                .build();
    }
}
