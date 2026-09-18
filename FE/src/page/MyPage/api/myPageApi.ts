// UI preview data. Replace with the account API response when its contract is ready.
// Never return or store actual brokerage credentials in the profile summary.
export interface AccountSummary {
  brokerName: string;
  accountSuffix: string;
  totalAssets: number;
  returnRate: number;
}

export const previewAccount: AccountSummary = {
  brokerName: "한국투자증권",
  accountSuffix: "1284",
  totalAssets: 12480000,
  returnRate: 6.21,
};
