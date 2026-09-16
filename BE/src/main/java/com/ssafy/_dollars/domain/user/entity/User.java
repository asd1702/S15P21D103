package com.ssafy._dollars.domain.user.entity;

import com.ssafy._dollars.global.entity.BaseTimeEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, length = 20)
    private Provider provider;

    @Column(name = "provider_user_id", nullable = false, length = 255)
    private String providerUserId;

    @Column(name = "user_email", length = 255)
    private String email;

    @Column(name = "user_name", nullable = false, length = 50)
    private String name;

    @Column(name = "profile_img", length = 500)
    private String profileImg;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 10)
    private Role role;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted;

    @Builder
    private User(Provider provider, String providerUserId, String email, String name, String profileImg, Role role) {
        this.provider = provider;
        this.providerUserId = providerUserId;
        this.email = email;
        this.name = name;
        this.profileImg = profileImg;
        this.role = role != null ? role : Role.USER;
        this.deleted = false;
    }

    /**
     * 프로필을 수정한다. {@code null} 인 필드는 건드리지 않는다 — PATCH 의미다.
     *
     * <p>이메일·provider 는 여기 없다. OAuth 제공자가 준 값이라 우리가 바꾸면
     * 다음 로그인 때 사용자 매칭이 어긋난다.</p>
     */
    public void updateProfile(String name, String profileImg) {
        if (name != null) {
            this.name = name;
        }
        if (profileImg != null) {
            this.profileImg = profileImg;
        }
    }
}
