export type CompanyCredentials = {
  appKey: string;
  appSecret: string;
  accountNumber: string;
};

export async function requestCompanyConnection(
  credentials: CompanyCredentials,
): Promise<{ ready: boolean }> {
  // Replace this validation-only response when the connection API is available.
  return { ready: Object.values(credentials).every((value) => value.trim()) };
}
