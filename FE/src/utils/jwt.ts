/** base64url 문자열을 UTF-8 문자열로 되돌립니다. */
const decodeBase64Url = (value: string): string => {
  const base64 = value.replace(/-/g, "+").replace(/_/g, "/");
  const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, "=");

  // atob은 바이트를 그대로 주므로, 한글이 섞여도 깨지지 않게 UTF-8로 다시 읽습니다.
  const bytes = Uint8Array.from(atob(padded), (char) => char.charCodeAt(0));
  return new TextDecoder().decode(bytes);
};

/** JWT payload의 exp를 밀리초로 돌려줍니다. 읽을 수 없으면 null입니다. */
const getExpiresAt = (token: string): number | null => {
  try {
    const payload = token.split(".")[1];
    if (!payload) return null;

    const { exp } = JSON.parse(decodeBase64Url(payload)) as { exp?: number };
    return typeof exp === "number" ? exp * 1000 : null;
  } catch {
    return null;
  }
};

/**
 * 토큰이 만료되었는지 확인합니다.
 * exp를 읽지 못하면 false를 돌려줍니다 — 서버의 401 응답으로 걸러내는 편이 안전합니다.
 */
export const isTokenExpired = (token: string): boolean => {
  const expiresAt = getExpiresAt(token);
  return expiresAt !== null && expiresAt <= Date.now();
};
