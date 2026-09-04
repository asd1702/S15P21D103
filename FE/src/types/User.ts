/** 로그인 응답의 사용자 정보. 헤더·마이페이지 등 여러 도메인이 함께 씁니다. */
export interface User {
  id: number;
  name: string;
  email: string;
  profileImg: string;
  // TODO: 백엔드에 USER 외 어떤 role이 있는지 확인 후 유니온 타입으로 좁히기
  role: string;
  /**
   * KIS 앱키·앱시크릿 연동 여부. 미연동이면 로그인 후 온보딩으로 보냅니다.
   * "첫 로그인"이 아니라 "미연동"으로 판단해야 건너뛴 사용자도 다시 유도할 수 있습니다.
   */
  // TODO: 백엔드와 필드명 확인 필요 (연동 여부를 내려주도록 요청한 상태)
  hasApiKey: boolean;
}
