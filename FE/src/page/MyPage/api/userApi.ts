import { authorizedRequest } from "../../../api/apiClient";

/**
 * GET /v1/users/me 응답.
 *
 * 서버가 내려주는 값만 그대로 담는다. role·providerUserId 같은 내부 식별 정보는
 * 응답에 없으므로 authStore 의 User 와는 별개의 타입으로 둔다.
 */
export interface UserProfile {
  userId: number;
  name: string;
  email: string;
  profileImg: string;
  provider: string;
}

export const getMyProfile = (): Promise<UserProfile> =>
  authorizedRequest<UserProfile>("/v1/users/me");

/**
 * PATCH /v1/users/me 요청.
 *
 * 두 필드 모두 선택이고, 보내지 않은(undefined) 필드는 서버가 건드리지 않는다.
 * 이메일은 OAuth 제공자 값이라 수정 대상이 아니다.
 */
export interface UserProfileUpdateRequest {
  name?: string;
  profileImg?: string;
}

export const updateMyProfile = (
  request: UserProfileUpdateRequest,
): Promise<UserProfile> =>
  authorizedRequest<UserProfile>("/v1/users/me", {
    method: "PATCH",
    body: JSON.stringify(request),
  });
