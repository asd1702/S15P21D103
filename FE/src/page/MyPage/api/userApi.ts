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
