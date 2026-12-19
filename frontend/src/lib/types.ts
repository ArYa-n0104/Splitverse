export type UUID = string;
export interface UserSummary { id: UUID; displayName: string; email: string; invited: boolean; hasUpi?: boolean }
export interface Amount { currency: string; amount: number }
export interface Me { id: UUID; email: string; displayName: string; defaultCurrency: string; twoFactorEnabled: boolean; recoveryCodesLeft: number;
  upiId: string | null; reminderEmails: boolean; admin?: boolean; monthlySummary?: boolean; demoUntil?: string | null }
export interface Person { user: UserSummary; friend: boolean; balance: Amount[] }
export interface Dashboard { totals: { currency: string; owedToMe: number; iOwe: number }[]; people: Person[] }
export interface Currency { code: string; name: string; digits: number }
export interface GroupListItem { id: UUID; name: string; kind: string; defaultCurrency: string; memberCount: number; myBalance: Amount[] }
export interface Debt { from: UUID; to: UUID; currency: string; amount: number }
export interface GroupDetail {
  group: { id: UUID; name: string; kind: string; defaultCurrency: string; simplifyDebts: boolean; createdBy: UUID; createdAt: string;
    editApproval: boolean; tripMode?: boolean };
  members: { userId: UUID; role: string }[];
  people: UserSummary[];
  debts: Debt[];
  net: Record<string, Record<UUID, number>>;
  myBalance: Amount[];
  iAmOwner: boolean;
  budget?: Budget | null;
}
export interface Budget { amountMinor: number; currency: string; spentMinor: number; percent: number; level: number }
export interface PendingChange {
  id: UUID; expenseId: UUID; description: string; kind: 'EDIT' | 'DELETE'; requestedBy: UUID; requestedAt: string;
  changes: string[]; canDecide: boolean; mine: boolean;
}
export interface PendingPayment {
  id: UUID; groupId: UUID | null; groupName: string | null; currency: string; amountMinor: number; date: string;
  fromUserId: UUID; toUserId: UUID; status: 'PENDING' | 'DISPUTED'; createdAt: string; fromName: string; toName: string;
}
export interface HistoryEntry { version: number; action: string; changedBy: UUID; approvedBy?: UUID | null; changedAt: string; changes: string[] }
export interface Explanation {
  withUserId: UUID; total: Amount[]; balance: Amount[]; truncated: boolean;
  lines: { expenseId: UUID; kind: 'EXPENSE' | 'PAYMENT'; description: string; date: string; groupId: UUID | null; groupName: string | null;
    currency: string; amountMinor: number; runningMinor: number }[];
  notCounted: { expenseId: UUID; date: string; currency: string; amountMinor: number; fromUserId: UUID; status: string }[];
  simplifiedGroups: { id: UUID; name: string }[];
  people: UserSummary[];
}
export interface ImportPreview {
  sha256: string; people: { name: string; used: boolean; suggestedUserId?: UUID | null }[]; expenses: number; payments: number;
  skipped: number; currencies: string[]; from: string; to: string; totalsChecked: boolean; alreadyImported: boolean;
  sample: { date: string; description: string; category: string; currency: string; costMinor: number; payment: boolean }[];
  members: UserSummary[];
}
export type SplitType = 'EQUAL' | 'EXACT' | 'PERCENT' | 'SHARES' | 'ADJUSTMENT';
export interface ExpenseSummary {
  id: UUID; kind: 'EXPENSE' | 'PAYMENT'; description: string; category: string; currency: string; totalMinor: number;
  date: string; groupId: UUID | null; groupName: string | null; payerIds: UUID[]; myPaid: number; myOwed: number;
  hasReceipt: boolean; commentCount: number; repeat: string; deletedAt: string | null; paymentStatus?: string | null;
}
export interface ExpensePage { items: ExpenseSummary[]; people: UserSummary[]; hasMore: boolean }
export interface Line { userId: UUID; amountMinor: number; inputValue: number | null }
export interface Comment { id: UUID; authorId: UUID; body: string; createdAt: string; mine: boolean }
export interface ExpenseDetail {
  id: UUID; kind: 'EXPENSE' | 'PAYMENT'; description: string; category: string; currency: string; totalMinor: number;
  date: string; notes: string | null; splitType: SplitType; groupId: UUID | null; groupName: string | null;
  payers: Line[]; shares: Line[]; repeat: string; nextRepeatOn: string | null; recurringSourceId: UUID | null;
  receipt: { contentType: string; sizeBytes: number } | null; comments: Comment[]; createdBy: UUID;
  createdAt: string; updatedAt: string; deletedAt: string | null; version: number; people: UserSummary[];
  paymentMethod?: string | null; paymentStatus?: string | null; pendingChange?: PendingChange | null;
  conversion?: Conversion | null;
}
/** A trip-mode expense: what was really paid, and the rate used to turn it into the table's currency. */
export interface Conversion { currency: string; totalMinor: number; rate: string; rateDate: string | null; source: string | null }
export interface FxRate { from: string; to: string; rate: string; rateDate: string; askedFor: string; source: string }
export interface InviteLinkStatus { active: boolean; expiresAt: string | null; joins: number; url?: string; token?: string }
export interface InvitePreview { groupId: UUID; groupName: string; memberCount: number; invitedBy: string; alreadyMember: boolean }
export interface ActivityItem {
  id: UUID; type: string; actorId: UUID; actorName: string; groupId: UUID | null; groupName: string | null;
  expenseId: UUID | null; summary: string; createdAt: string; unread: boolean;
}
export interface SessionInfo { id: string; ip: string; userAgent: string; signedInAt: string; lastSeenAt: string; current: boolean }
export interface SecurityEvent { event: string; ip: string; userAgent: string; detail: string | null; createdAt: string }

export const CATEGORIES = ['general', 'food', 'groceries', 'rent', 'utilities', 'transport', 'travel', 'stay',
  'entertainment', 'shopping', 'health', 'gifts', 'education', 'other'] as const;
export const GROUP_KINDS = ['HOME', 'TRIP', 'COUPLE', 'WORK', 'OTHER'] as const;
export const REPEATS = ['NONE', 'WEEKLY', 'FORTNIGHTLY', 'MONTHLY', 'YEARLY'] as const;

export interface PayLink { payeeId: UUID; payeeName: string; upiId: string; amountMinor: number; uri: string }
export interface ReminderSent { toUserId: UUID; owed: string; emailed: boolean; nextAllowedAt: string }
export interface ScanResult {
  merchant: string | null; date: string | null; totalMinor: number | null; currency: string | null; category: string | null;
  items: { name: string; amountMinor: number }[]; totalFromLabel: boolean; text: string;
}
export interface Insights {
  scope: 'group' | 'me'; currency: string | null; currencies: string[]; months: number; from: string;
  totalMinor: number; myShareMinor: number;
  byMonth: { month: string; totalMinor: number; myShareMinor: number }[];
  byCategory: { category: string; totalMinor: number; myShareMinor: number }[];
  byPerson: { userId: UUID; name: string; paidMinor: number; shareMinor: number }[] | null;
  byTable: { groupId: UUID | null; name: string; myShareMinor: number }[] | null;
}
