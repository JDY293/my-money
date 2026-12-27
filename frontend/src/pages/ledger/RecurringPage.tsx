import React, { useCallback, useEffect, useState } from 'react';
import { Plus } from 'lucide-react';
import { Badge, Button, Card, EmptyState, ErrorState, Modal, PageHeader, SkeletonBlock } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { Account, Category, Frequency, RecurringOccurrence, RecurringRule } from '../../types/domain';
import { formatKRW, getTodayKST } from '../../utils/format';

const FREQ_LABELS: Record<Frequency, string> = {
  DAILY: '매일',
  WEEKLY: '매주',
  MONTHLY: '매월',
  YEARLY: '매년',
};

export const RecurringPage: React.FC = () => {
  const { dataVersion, bumpDataVersion, showToast } = useApp();
  const [rules, setRules] = useState<RecurringRule[]>([]);
  const [due, setDue] = useState<RecurringOccurrence[]>([]);
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [categories, setCategories] = useState<Category[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const [modalOpen, setModalOpen] = useState(false);
  const [txType, setTxType] = useState<'EXPENSE' | 'INCOME'>('EXPENSE');
  const [title, setTitle] = useState('');
  const [amount, setAmount] = useState('');
  const [categoryId, setCategoryId] = useState('');
  const [accountId, setAccountId] = useState('');
  const [frequency, setFrequency] = useState<Frequency>('MONTHLY');
  const [startDate, setStartDate] = useState(getTodayKST());

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const [r, d, a, c] = await Promise.all([
        services.recurring.listRules(),
        services.recurring.listDueOccurrences(),
        services.accounts.list(),
        services.categories.list(),
      ]);
      setRules(r);
      setDue(d);
      setAccounts(a);
      setCategories(c);
      setAccountId((prev) => prev || a[0]?.id || '');
      setCategoryId((prev) => prev || c.find((x) => x.txType === 'EXPENSE')?.id || '');
    } catch (err) {
      setError(err instanceof Error ? err.message : '반복 거래를 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  const handleConfirm = async (occId: string) => {
    await services.recurring.confirmOccurrence(occId);
    bumpDataVersion();
    showToast('예정 거래가 실제 거래로 반영되었습니다.', 'success');
  };

  const handleSkip = async (occId: string) => {
    await services.recurring.skipOccurrence(occId);
    bumpDataVersion();
    showToast('이번 예정 거래를 건너뛰었습니다.');
  };

  const handleAddRule = async (e: React.FormEvent) => {
    e.preventDefault();
    await services.recurring.createRule({
      txType,
      title: title.trim(),
      amount: Math.round(Number(amount) || 0),
      categoryId,
      accountId,
      frequency,
      startDate,
      endDate: null,
    });
    setModalOpen(false);
    setTitle('');
    setAmount('');
    bumpDataVersion();
    showToast('반복 거래 규칙이 추가되었습니다.', 'success');
  };

  const handleToggle = async (r: RecurringRule) => {
    await services.recurring.setRuleActive(r.id, !r.isActive);
    bumpDataVersion();
  };

  const handleDelete = async (id: string) => {
    if (!window.confirm('이 반복 거래 규칙을 삭제할까요?')) return;
    await services.recurring.removeRule(id);
    bumpDataVersion();
    showToast('규칙이 삭제되었습니다.');
  };

  if (loading) return <Card><SkeletonBlock height={200} /></Card>;
  if (error) return <ErrorState message={error} onRetry={load} />;

  return (
    <div className="stack-md">
      <PageHeader
        title="반복 거래 관리"
        description="예정 거래를 중복 없이 실제 거래로 반영합니다."
        actions={
          <Button variant="primary" size="sm" onClick={() => setModalOpen(true)}>
            <Plus size={14} aria-hidden="true" />
            규칙 추가
          </Button>
        }
      />

      {due.length > 0 && (
        <Card className="stack-sm">
          <div className="row-between">
            <h2 className="card-title">반영 대기 예정 거래 ({due.length}건)</h2>
            <Badge variant="warning">확인 필요</Badge>
          </div>
          {due.map((occ) => (
            <div key={occ.id} className="banner banner-warning" style={{ alignItems: 'center', flexWrap: 'wrap' }}>
              <div>
                <strong>{occ.title}</strong> · <span className="tabular-nums">{occ.scheduledDate}</span> ·{' '}
                <strong className="tabular-nums">{formatKRW(occ.amount)}</strong>
              </div>
              <div className="row">
                <Button variant="outline" size="sm" onClick={() => handleSkip(occ.id)}>건너뛰기</Button>
                <Button variant="primary" size="sm" onClick={() => handleConfirm(occ.id)}>실제 거래로 반영</Button>
              </div>
            </div>
          ))}
        </Card>
      )}

      <Card>
        <h2 className="card-title" style={{ marginBottom: 12 }}>등록된 반복 규칙</h2>
        {rules.length === 0 ? (
          <EmptyState title="등록된 반복 거래 규칙이 없습니다." />
        ) : (
          <div className="stack-sm">
            {rules.map((r) => (
              <div key={r.id} className="kv-row" style={{ flexWrap: 'wrap' }}>
                <div>
                  <div className="row" style={{ gap: 6 }}>
                    <strong>{r.title}</strong>
                    <Badge variant={r.isActive ? 'success' : 'neutral'}>{r.isActive ? '활성' : '중지'}</Badge>
                  </div>
                  <div className="text-muted" style={{ fontSize: 12 }}>
                    {FREQ_LABELS[r.frequency]} · 다음 예정일 {r.nextDate}
                  </div>
                </div>
                <div className="row" style={{ gap: 8 }}>
                  <strong className={`tabular-nums ${r.txType === 'INCOME' ? 'text-income' : 'text-expense'}`}>
                    {formatKRW(r.amount)}
                  </strong>
                  <Button variant="outline" size="sm" onClick={() => handleToggle(r)}>
                    {r.isActive ? '중지' : '재개'}
                  </Button>
                  <Button variant="danger" size="sm" onClick={() => handleDelete(r.id)}>삭제</Button>
                </div>
              </div>
            ))}
          </div>
        )}
      </Card>

      <Modal open={modalOpen} title="반복 거래 규칙 추가" onClose={() => setModalOpen(false)}>
        <form className="stack-md" onSubmit={handleAddRule}>
          <div className="field">
            <label className="field-label" htmlFor="rec-type">유형</label>
            <select id="rec-type" className="select" value={txType} onChange={(e) => setTxType(e.target.value as 'EXPENSE' | 'INCOME')}>
              <option value="EXPENSE">지출</option>
              <option value="INCOME">수입</option>
            </select>
          </div>
          <div className="field">
            <label className="field-label" htmlFor="rec-title">제목</label>
            <input id="rec-title" className="input" placeholder="예: 월세, 넷플릭스" value={title} onChange={(e) => setTitle(e.target.value)} required />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="rec-amount">금액 (원)</label>
            <input id="rec-amount" type="number" min={1} className="input tabular-nums" value={amount} onChange={(e) => setAmount(e.target.value)} required />
          </div>
          <div className="grid-2">
            <div className="field">
              <label className="field-label" htmlFor="rec-cat">카테고리</label>
              <select id="rec-cat" className="select" value={categoryId} onChange={(e) => setCategoryId(e.target.value)}>
                {categories.filter((c) => c.txType === txType).map((c) => (
                  <option key={c.id} value={c.id}>{c.name}</option>
                ))}
              </select>
            </div>
            <div className="field">
              <label className="field-label" htmlFor="rec-acc">계좌</label>
              <select id="rec-acc" className="select" value={accountId} onChange={(e) => setAccountId(e.target.value)}>
                {accounts.map((a) => (
                  <option key={a.id} value={a.id}>{a.name}</option>
                ))}
              </select>
            </div>
          </div>
          <div className="grid-2">
            <div className="field">
              <label className="field-label" htmlFor="rec-freq">반복 주기</label>
              <select id="rec-freq" className="select" value={frequency} onChange={(e) => setFrequency(e.target.value as Frequency)}>
                <option value="MONTHLY">매월</option>
                <option value="WEEKLY">매주</option>
                <option value="DAILY">매일</option>
                <option value="YEARLY">매년</option>
              </select>
            </div>
            <div className="field">
              <label className="field-label" htmlFor="rec-start">시작일</label>
              <input id="rec-start" type="date" className="input" value={startDate} onChange={(e) => setStartDate(e.target.value)} required />
            </div>
          </div>
          <Button type="submit" variant="primary" fullWidth>규칙 저장</Button>
        </form>
      </Modal>
    </div>
  );
};
