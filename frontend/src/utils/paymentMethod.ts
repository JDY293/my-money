import type { BuiltInPaymentMethod, CustomPaymentMethod, PaymentMethod } from '../types/domain';

export const PAYMENT_METHOD_LABELS: Record<BuiltInPaymentMethod, string> = {
  CASH: '현금',
  TRANSFER: '계좌이체',
  DEBIT_CARD: '체크카드',
  CREDIT_CARD: '신용카드',
  OTHER: '기타',
};

export const PAYMENT_METHOD_OPTIONS: Array<{ value: BuiltInPaymentMethod; label: string }> = [
  { value: 'CASH', label: '현금' },
  { value: 'TRANSFER', label: '계좌이체' },
  { value: 'DEBIT_CARD', label: '체크카드' },
  { value: 'CREDIT_CARD', label: '신용카드' },
  { value: 'OTHER', label: '기타' },
];

export const MAX_CUSTOM_PAYMENT_METHOD_LENGTH = 40;

export function getPaymentMethodLabel(
  method?: PaymentMethod | string | null,
  snapshotName?: string | null
): string {
  if (snapshotName && snapshotName.trim().length > 0) {
    return snapshotName;
  }
  if (!method) return PAYMENT_METHOD_LABELS.CASH;
  return PAYMENT_METHOD_LABELS[method as BuiltInPaymentMethod] ?? PAYMENT_METHOD_LABELS.CASH;
}

export function buildPaymentMethodOptions(
  customMethods: CustomPaymentMethod[]
): Array<{ value: string; label: string; isCustom: boolean }> {
  return [
    ...PAYMENT_METHOD_OPTIONS.map((opt) => ({ ...opt, isCustom: false })),
    ...customMethods.map((item) => ({ value: item.code, label: item.name, isCustom: true })),
  ];
}
