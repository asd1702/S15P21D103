package com.ssafy._dollars.domain.auth.service;

import com.ssafy._dollars.domain.auth.client.GoogleOAuthClient;
import com.ssafy._dollars.domain.auth.dto.response.GoogleTokenResponse;
import com.ssafy._dollars.domain.auth.dto.response.GoogleUserInfo;
import com.ssafy._dollars.domain.auth.dto.response.LoginResult;
import com.ssafy._dollars.domain.auth.jwt.JwtProvider;
import com.ssafy._dollars.domain.user.entity.Provider;
import com.ssafy._dollars.domain.user.entity.User;
import com.ssafy._dollars.domain.user.repository.UserRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final GoogleOAuthClient googleOAuthClient;
    private final UserRepository userRepository;
    private final JwtProvider jwtProvider;

    @Transactional
    public LoginResult loginWithGoogle(String code) {
        GoogleTokenResponse token = googleOAuthClient.getAccessToken(code);
        GoogleUserInfo info = googleOAuthClient.getUserInfo(token.accessToken());

        User user = userRepository.findByProviderAndProviderUserId(Provider.GOOGLE, info.sub())
                .orElse(null);
//        DB에 사용자가 없으면
        if(user == null){
            user = userRepository.save(
                    User.builder()
                            .name(resolveName(info))
                            .email(info.email())
                            .provider(Provider.GOOGLE)
                            .providerUserId(info.sub())
                            .profileImg(info.picture())
                            .build()
            );
        }

        String accessToken = jwtProvider.createAccessToken(user.getId(), user.getRole());
        String refreshToken = jwtProvider.createRefreshToken(user.getId());

        return new LoginResult(accessToken, refreshToken, user);
    }

    private String resolveName(GoogleUserInfo info) {
        if (info.name() != null && !info.name().isBlank()) return info.name();
        if (info.email() != null) return info.email().split("@")[0];
        return "사용자";
    }

}
