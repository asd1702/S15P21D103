/** 백엔드 UserSummary.role이 정의한 두 값입니다. */
export type UserRole = "USER" | "ADMIN";

/** 로그인 응답의 사용자 정보. 헤더·마이페이지 등 여러 도메인이 함께 씁니다. */
export interface User {
  id: number;
  name: string;
  email: string;
  profileImg: string;
  role: UserRole;
  /**
   * KIS 앱키·앱시크릿 연동 여부. 미연동이면 로그인 후 온보딩으로 보냅니다.
   * "첫 로그인"이 아니라 "미연동"으로 판단해야 건너뛴 사용자도 다시 유도할 수 있습니다.
   *
   * TODO: 현재 UserSummary 응답에 없는 필드입니다. 백엔드에 추가를 요청한 상태라
   * optional로 두었고, 값이 없는 동안에는 모든 사용자가 온보딩으로 향합니다.
   */
  hasApiKey?: boolean;
}
