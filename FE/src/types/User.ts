/** 백엔드 UserSummary.role이 정의한 두 값입니다. */
export type UserRole = "USER" | "ADMIN";

/** 로그인 응답의 사용자 정보. 헤더·마이페이지 등 여러 도메인이 함께 씁니다. */
export interface User {
  id: number;
  name: string;
  email: string;
  profileImg: string;
  role: UserRole;
}
