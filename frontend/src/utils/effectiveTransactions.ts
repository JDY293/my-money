import type { Transaction } from '../types/domain';

/**
 * Backend LedgerService.supersededTxIds와 동일한 기준:
 * 목록 내 다른 거래의 originalTxId로 참조된 거래 ID 집합을 반환한다.
 * 단순 집합 수집(O(N))이므로 순환 참조나 존재하지 않는 참조에도 무한 반복하지 않는다.
 */
export function getSupersededTxIds(txs: readonly Transaction[]): Set<string> {
  const superseded = new Set<string>();
  for (const tx of txs) {
    if (tx.originalTxId) {
      superseded.add(tx.originalTxId);
    }
  }
  return superseded;
}

/**
 * Backend LedgerService.isEffectiveTx와 동일한 기준:
 * 1) CANCELED 상태 제외
 * 2) 다른 거래의 originalTxId로 참조된(대체된) 거래 제외
 * sourceType은 유효성 판단에 영향을 주지 않는다.
 */
export function isEffectiveTransaction(
  tx: Transaction,
  supersededIds: ReadonlySet<string>,
): boolean {
  return tx.txStatus !== 'CANCELED' && !supersededIds.has(tx.id);
}

/**
 * Backend effectiveTransactions 기준의 유효 거래 목록만 반환한다.
 * 원본 배열과 이력(취소·정정 거래)은 변경하지 않는다.
 */
export function getEffectiveTransactions(txs: readonly Transaction[]): Transaction[] {
  const supersededIds = getSupersededTxIds(txs);
  return txs.filter((tx) => isEffectiveTransaction(tx, supersededIds));
}

export interface EffectiveTransactionSummary {
  income: number;
  expense: number;
  net: number;
}

/**
 * 유효 거래 기준으로 수입/지출/순수익 합계를 계산한다.
 */
export function summarizeEffectiveTransactions(
  txs: readonly Transaction[],
): EffectiveTransactionSummary {
  const effective = getEffectiveTransactions(txs);
  let income = 0;
  let expense = 0;
  for (const tx of effective) {
    if (tx.txType === 'INCOME') income += tx.amount;
    else if (tx.txType === 'EXPENSE') expense += tx.amount;
  }
  return { income, expense, net: income - expense };
}
