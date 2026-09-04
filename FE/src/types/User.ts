/** 로그인 응답의 사용자 정보. 헤더·마이페이지 등 여러 도메인이 함께 씁니다. */
export interface User {
  id: number;
  name: string;
  email: string;
  profileImg: string;
  // TODO: 백엔드에 USER 외 어떤 role이 있는지 확인 후 유니온 타입으로 좁히기
  role: string;
}
