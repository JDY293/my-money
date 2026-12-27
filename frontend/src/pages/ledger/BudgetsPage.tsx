import React, { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Badge, Button, Card, ErrorState, PageHeader, ProgressBar, SkeletonBlock } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { Budget } from '../../types/domain';
import { formatAmountInput, formatKRW, formatYearMonthLabel, parseAmountInput } from '../../utils/format';

export const BudgetsPage: React.FC = () => {
  const { yearMonth, dataVersion, bumpDataVersion, showToast } = useApp();
  const [budget, setBudget] = useState<Budget | null>(null);
  const [amountInput, setAmountInput] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const b = await services.budgets.getMonthBudget(yearMonth);
      setBudget(b);
      setAmountInput(b ? b.amount.toLocaleString('ko-KR') : '');
    } catch (err) {
      setError(err instanceof Error ? err.message : '예산 정보를 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [yearMonth, dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    const amount = parseAmountInput(amountInput);
    if (amount < 0) return;
    setSaving(true);
    try {
      const saved = await services.budgets.saveMonthBudget(yearMonth, amount);
      setBudget(saved);
      bumpDataVersion();
      showToast('월간 예산이 저장되었습니다.', 'success');
    } finally {
      setSaving(false);
    }
  };

  if (loading) return <Card><SkeletonBlock height={200} /></Card>;
  if (error) return <ErrorState message={error} onRetry={load} />;

  return (
    <div style={{ maxWidth: 800, margin: '0 auto' }} className="stack-md">
      <PageHeader
        title={`${formatYearMonthLabel(yearMonth)} 예산 관리`}
        description="이체를 제외한 실제 지출 기준으로 예산 사용률을 추적합니다."
      />

      <div className="grid-2">
        <Card className="stack-md">
          <div className="card-header" style={{ marginBottom: 0 }}>
            <h2 className="card-title">이번 달 예산 현황</h2>
            {budget ? (
              <Badge variant={budget.usageRate > 100 ? 'danger' : 'success'}>
                {budget.usageRate}% {budget.usageRate > 100 ? '초과' : ''}
              </Badge>
            ) : (
              <Badge variant="neutral">미설정</Badge>
            )}
          </div>
          {budget ? (
            <>
              <ProgressBar value={budget.usageRate} danger={budget.usageRate > 100} />
              <div>
                <div className="kv-row"><span className="text-muted">전체 예산</span><strong className="tabular-nums">{formatKRW(budget.amount)}</strong></div>
                <div className="kv-row"><span className="text-muted">현재 지출 (이체 제외)</span><strong className="tabular-nums text-expense">{formatKRW(budget.spent)}</strong></div>
                <div className="kv-row">
                  <span className="text-muted">잔여 예산</span>
                  <strong className={`tabular-nums ${budget.remaining < 0 ? 'text-expense' : 'text-income'}`}>
                    {formatKRW(budget.remaining)}
                  </strong>
                </div>
              </div>
              {budget.usageRate > 100 && (
                <div className="banner banner-danger">
                  <span>예산을 초과했습니다.</span>
                  <Link to="/transactions?type=EXPENSE" className="btn-link font-semibold">지출 보기</Link>
                </div>
              )}
            </>
          ) : (
            <p className="text-muted" style={{ margin: 0 }}>오른쪽 폼에서 이번 달 전체 예산을 설정해 보세요.</p>
          )}
        </Card>

        <Card>
          <h2 className="card-title" style={{ marginBottom: 16 }}>전체 예산 설정</h2>
          <form className="stack-md" onSubmit={handleSave}>
            <div className="field">
              <label className="field-label" htmlFor="budget-amount">월간 예산 금액 (원)</label>
              <input
                id="budget-amount"
                type="text"
                inputMode="numeric"
                className="input input-amount"
                placeholder="1,500,000"
                value={amountInput}
                onChange={(e) => setAmountInput(formatAmountInput(e.target.value))}
                required
              />
            </div>
            <Button type="submit" variant="primary" fullWidth loading={saving}>
              예산 저장하기
            </Button>
          </form>
        </Card>
      </div>
    </div>
  );
};
