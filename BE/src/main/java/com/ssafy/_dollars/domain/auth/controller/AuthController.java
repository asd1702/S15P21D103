package com.ssafy._dollars.domain.auth.controller;


import com.ssafy._dollars.domain.auth.dto.request.GoogleLogin;
import com.ssafy._dollars.domain.auth.dto.response.LoginResponse;
import com.ssafy._dollars.domain.auth.dto.response.LoginResult;
import com.ssafy._dollars.domain.auth.jwt.JwtProvider;
import com.ssafy._dollars.domain.auth.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

@RestController
@RequiredArgsConstructor
@RequestMapping(value = "/api/v1/auth", produces = MediaType.APPLICATION_JSON_VALUE)
public class AuthController {

    private final AuthService authService;
    private final JwtProvider jwtProvider;

    @Value("${cookie.secure}")
    private boolean cookieSecure;

    @PostMapping(value = "/google")
    public ResponseEntity<LoginResponse>
    oauthGoogle(@RequestBody @Valid GoogleLogin request){
        String code = request.code();
        LoginResult res = authService.loginWithGoogle(code);
        ResponseCookie cookie = ResponseCookie.from("refreshToken", res.refreshToken())
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(Duration.ofMillis(jwtProvider.getRefreshExpMs()))
                .build();
        return ResponseEntity.status(HttpStatus.OK)
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(res.toResponse());
    }
}
