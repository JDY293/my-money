import { describe, expect, it } from 'vitest';
import type { Transaction } from '../types/domain';
import {
  getEffectiveTransactions,
  getSupersededTxIds,
  isEffectiveTransaction,
  summarizeEffectiveTransactions,
} from '../utils/effectiveTransactions';

function makeTx(overrides: Partial<Transaction> & { id: string }): Transaction {
  return {
    txType: 'EXPENSE',
    amount: 10000,
    txDate: '2026-12-28',
    categoryId: null,
    accountId: 'acc-1',
    fromAccountId: null,
    toAccountId: null,
    recurringRuleId: null,
    title: '테스트 가맹점',
    memo: '',
    sourceType: 'ANDROID_NOTIFICATION',
    externalTxId: null,
    importHash: null,
    txStatus: 'NORMAL',
    originalTxId: null,
    createdAt: '2026-12-28T09:00:00Z',
    updatedAt: '2026-12-28T09:00:00Z',
    ...overrides,
  };
}

describe('effectiveTransactions (Backend LedgerService parity)', () => {
  it('1. 정상 거래 합계 (수입/지출/이체 구분)', () => {
    const txs = [
      makeTx({ id: 't1', txType: 'INCOME', amount: 50000 }),
      makeTx({ id: 't2', txType: 'EXPENSE', amount: 12000 }),
      makeTx({ id: 't3', txType: 'TRANSFER', amount: 30000 }),
    ];
    expect(summarizeEffectiveTransactions(txs)).toEqual({
      income: 50000,
      expense: 12000,
      net: 38000,
    });
  });

  it('2. 취소 거래 제외', () => {
    const txs = [
      makeTx({ id: 't1', amount: 10000, txStatus: 'NORMAL' }),
      makeTx({ id: 't2', amount: 5000, txStatus: 'CANCELED' }),
    ];
    expect(summarizeEffectiveTransactions(txs).expense).toBe(10000);
  });

  it('3. 취소된 원거래 제외 (A 10,000 -> CANCELED B 10,000 => 0)', () => {
    const txs = [
      makeTx({ id: 'A', amount: 10000, txStatus: 'NORMAL' }),
      makeTx({ id: 'B', amount: 10000, txStatus: 'CANCELED', originalTxId: 'A' }),
    ];
    expect(getEffectiveTransactions(txs)).toHaveLength(0);
    expect(summarizeEffectiveTransactions(txs).expense).toBe(0);
  });

  it('4. 정정 거래 연결 후 정정 거래만 반영 (A 10,000 -> B 8,000 => 8,000)', () => {
    const txs = [
      makeTx({ id: 'A', amount: 10000, txStatus: 'NORMAL' }),
      makeTx({ id: 'B', amount: 8000, txStatus: 'CORRECTED', originalTxId: 'A' }),
    ];
    const effective = getEffectiveTransactions(txs);
    expect(effective.map((t) => t.id)).toEqual(['B']);
    expect(summarizeEffectiveTransactions(txs).expense).toBe(8000);
  });

  it('5. 2단계 정정 체인 (A 10,000 -> B 8,000 -> C 7,000 => 7,000)', () => {
    const txs = [
      makeTx({ id: 'A', amount: 10000, txStatus: 'NORMAL' }),
      makeTx({ id: 'B', amount: 8000, txStatus: 'CORRECTED', originalTxId: 'A' }),
      makeTx({ id: 'C', amount: 7000, txStatus: 'CORRECTED', originalTxId: 'B' }),
    ];
    const effective = getEffectiveTransactions(txs);
    expect(effective.map((t) => t.id)).toEqual(['C']);
    expect(summarizeEffectiveTransactions(txs).expense).toBe(7000);
  });

  it('6. 3단계 이상 정정 체인 (A -> B -> C -> D => D만 반영)', () => {
    const txs = [
      makeTx({ id: 'A', amount: 10000, txStatus: 'NORMAL' }),
      makeTx({ id: 'B', amount: 9000, txStatus: 'CORRECTED', originalTxId: 'A' }),
      makeTx({ id: 'C', amount: 8000, txStatus: 'CORRECTED', originalTxId: 'B' }),
      makeTx({ id: 'D', amount: 6500, txStatus: 'CORRECTED', originalTxId: 'C' }),
    ];
    const effective = getEffectiveTransactions(txs);
    expect(effective.map((t) => t.id)).toEqual(['D']);
    expect(summarizeEffectiveTransactions(txs).expense).toBe(6500);
  });

  it('7. 정정 거래 연결 해제 (A 10,000, CORRECTED B 8,000 unlinked => 18,000)', () => {
    const txs = [
      makeTx({ id: 'A', amount: 10000, txStatus: 'NORMAL', originalTxId: null }),
      makeTx({ id: 'B', amount: 8000, txStatus: 'CORRECTED', originalTxId: null }),
    ];
    expect(getEffectiveTransactions(txs).map((t) => t.id)).toEqual(['A', 'B']);
    expect(summarizeEffectiveTransactions(txs).expense).toBe(18000);
  });

  it('8. 연결되지 않은 CORRECTED 거래는 기존 Backend 정책대로 포함', () => {
    const txs = [makeTx({ id: 'B', amount: 8000, txStatus: 'CORRECTED', originalTxId: null })];
    expect(summarizeEffectiveTransactions(txs).expense).toBe(8000);
  });

  it('9. 연결되지 않은 CANCELED 거래는 기존 Backend 정책대로 제외', () => {
    const txs = [makeTx({ id: 'B', amount: 8000, txStatus: 'CANCELED', originalTxId: null })];
    expect(summarizeEffectiveTransactions(txs).expense).toBe(0);
  });

  it('10. sourceType(EXCEL_IMPORT / MANUAL / ANDROID_NOTIFICATION)은 계산 기준에 영향 없음', () => {
    const txs = [
      makeTx({ id: 'e1', amount: 1000, sourceType: 'EXCEL_IMPORT' }),
      makeTx({ id: 'm1', amount: 2000, sourceType: 'MANUAL' }),
      makeTx({ id: 'a1', amount: 3000, sourceType: 'ANDROID_NOTIFICATION' }),
      makeTx({ id: 'a2', amount: 4000, sourceType: 'ANDROID_NOTIFICATION', txStatus: 'CORRECTED', originalTxId: 'm1' }),
    ];
    expect(summarizeEffectiveTransactions(txs).expense).toBe(1000 + 3000 + 4000);
  });

  it('11. 순환 참조 및 존재하지 않는 참조에도 무한 반복 없이 종료', () => {
    const cyclic = [
      makeTx({ id: 'A', amount: 10000, originalTxId: 'B' }),
      makeTx({ id: 'B', amount: 8000, originalTxId: 'A' }),
      makeTx({ id: 'S', amount: 5000, originalTxId: 'S' }),
      makeTx({ id: 'D', amount: 3000, originalTxId: 'non-existent-id' }),
    ];
    const superseded = getSupersededTxIds(cyclic);
    expect(superseded.has('A')).toBe(true);
    expect(superseded.has('B')).toBe(true);
    expect(superseded.has('S')).toBe(true);
    expect(superseded.has('non-existent-id')).toBe(true);
    expect(isEffectiveTransaction(cyclic[3], superseded)).toBe(true);
    expect(summarizeEffectiveTransactions(cyclic).expense).toBe(3000);
  });

  it('12. Backend supersededTxIds / isEffectiveTx와 동일한 결과 산출 및 원본 불변', () => {
    const txs = [
      makeTx({ id: 'o1', txType: 'EXPENSE', amount: 10000 }),
      makeTx({ id: 'c1', txType: 'EXPENSE', amount: 8000, txStatus: 'CORRECTED', originalTxId: 'o1' }),
      makeTx({ id: 'o2', txType: 'EXPENSE', amount: 20000 }),
      makeTx({ id: 'x1', txType: 'EXPENSE', amount: 20000, txStatus: 'CANCELED', originalTxId: 'o2' }),
      makeTx({ id: 'i1', txType: 'INCOME', amount: 100000 }),
    ];
    const snapshot = JSON.stringify(txs);
    const backendSuperseded = new Set(txs.map((t) => t.originalTxId).filter(Boolean));
    const backendEffective = txs.filter(
      (t) => t.txStatus !== 'CANCELED' && !backendSuperseded.has(t.id),
    );
    expect(getEffectiveTransactions(txs)).toEqual(backendEffective);
    expect(summarizeEffectiveTransactions(txs)).toEqual({
      income: 100000,
      expense: 8000,
      net: 92000,
    });
    expect(JSON.stringify(txs)).toBe(snapshot);
  });
});
