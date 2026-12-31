import React, { useCallback, useEffect, useState } from 'react';
import { Plus } from 'lucide-react';
import { Badge, Button, Card, EmptyState, ErrorState, Modal, PageHeader, ProgressBar, SkeletonBlock } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { Account, SavingsGoal } from '../../types/domain';
import { formatKRW } from '../../utils/format';

const calcCappedRate = (current: number, target: number): number => {
  if (target <= 0) return 0;
  return Math.max(0, Math.min(100, Math.round((current / target) * 100)));
};

export const SavingsPage: React.FC = () => {
  const { dataVersion, bumpDataVersion, showToast } = useApp();
  const [goals, setGoals] = useState<SavingsGoal[]>([]);
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<SavingsGoal | null>(null);
  const [name, setName] = useState('');
  const [targetAmount, setTargetAmount] = useState('');
  const [currentAmount, setCurrentAmount] = useState('0');
  const [targetDate, setTargetDate] = useState('');

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const [goalRows, accountRows] = await Promise.all([
        services.savings.list(),
        services.accounts.list(),
      ]);
      setGoals(goalRows);
      setAccounts(accountRows);
    } catch (err) {
      setError(err instanceof Error ? err.message : '저축 목표를 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  const openCreate = () => {
    setEditing(null);
    setName('');
    setTargetAmount('');
    setCurrentAmount('0');
    setTargetDate('');
    setModalOpen(true);
  };

  const openEdit = (g: SavingsGoal) => {
    setEditing(g);
    setName(g.name);
    setTargetAmount(String(g.targetAmount));
    setCurrentAmount(String(g.currentAmount));
    setTargetDate(g.targetDate ?? '');
    setModalOpen(true);
  };

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    const payload = {
      name: name.trim(),
      targetAmount: Math.round(Number(targetAmount) || 0),
      currentAmount: Math.round(Number(currentAmount) || 0),
      targetDate: targetDate || null,
    };
    if (editing) {
      await services.savings.update(editing.id, payload);
      showToast('저축 목표가 수정되었습니다.', 'success');
    } else {
      await services.savings.create(payload);
      showToast('저축 목표가 추가되었습니다.', 'success');
    }
    setModalOpen(false);
    bumpDataVersion();
  };

  const handleDelete = async (id: string) => {
    if (!window.confirm('이 저축 목표를 삭제할까요?')) return;
    await services.savings.remove(id);
    bumpDataVersion();
    showToast('저축 목표가 삭제되었습니다.');
  };

  const activeNetWorth = accounts.filter((a) => a.isActive).reduce((s, a) => s + a.balance, 0);
  const totalTarget = goals.reduce((s, g) => s + g.targetAmount, 0);
  const totalCurrent = activeNetWorth;
  const overallRate = calcCappedRate(totalCurrent, totalTarget);

  return (
    <div className="stack-md">
      <PageHeader
        title="저축 목표 관리"
        description="대시보드 총 순자산(활성 계좌 합계)과 연동해 목표 진행률을 추적합니다."
        actions={
          <Button variant="primary" size="sm" onClick={openCreate}>
            <Plus size={14} aria-hidden="true" />
            목표 추가
          </Button>
        }
      />

      <Card className="stack-sm">
        <div className="row-between">
          <span className="font-semibold">전체 저축 목표 달성률 (순자산 자동 연동)</span>
          <Badge variant="success">{overallRate}%</Badge>
        </div>
        <ProgressBar value={overallRate} />
        <div className="text-muted tabular-nums" style={{ fontSize: 13 }}>
          현재 순자산 {formatKRW(totalCurrent)} / 총 목표 {formatKRW(totalTarget)}
        </div>
      </Card>

      {loading ? (
        <Card><SkeletonBlock height={180} /></Card>
      ) : error ? (
        <ErrorState message={error} onRetry={load} />
      ) : goals.length === 0 ? (
        <Card><EmptyState title="등록된 저축 목표가 없습니다." /></Card>
      ) : (
        <div className="grid-2">
          {goals.map((g) => {
            const rate = calcCappedRate(activeNetWorth, g.targetAmount);
            return (
              <Card key={g.id} className="stack-sm">
                <div className="row-between">
                  <strong style={{ fontSize: 15 }}>{g.name}</strong>
                  <Badge variant={rate >= 100 ? 'success' : 'info'}>{rate}%</Badge>
                </div>
                <ProgressBar value={rate} />
                <div className="row-between" style={{ fontSize: 13 }}>
                  <span className="tabular-nums">{formatKRW(activeNetWorth)} / {formatKRW(g.targetAmount)}</span>
                  <span className="text-muted tabular-nums">{g.targetDate || '기한 없음'}</span>
                </div>
                <div className="text-muted tabular-nums" style={{ fontSize: 12 }}>
                  저장된 수동 적립액: {formatKRW(g.currentAmount)}
                </div>
                <div className="row">
                  <Button variant="outline" size="sm" onClick={() => openEdit(g)}>수정</Button>
                  <Button variant="danger" size="sm" onClick={() => handleDelete(g.id)}>삭제</Button>
                </div>
              </Card>
            );
          })}
        </div>
      )}

      <Modal open={modalOpen} title={editing ? '저축 목표 수정' : '저축 목표 추가'} onClose={() => setModalOpen(false)}>
        <form className="stack-md" onSubmit={handleSave}>
          <div className="field">
            <label className="field-label" htmlFor="sav-name">목표 이름</label>
            <input id="sav-name" className="input" value={name} onChange={(e) => setName(e.target.value)} required />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="sav-target">목표 금액 (원)</label>
            <input id="sav-target" type="number" min={1} className="input tabular-nums" value={targetAmount} onChange={(e) => setTargetAmount(e.target.value)} required />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="sav-current">현재 적립액 (원)</label>
            <input id="sav-current" type="number" min={0} className="input tabular-nums" value={currentAmount} onChange={(e) => setCurrentAmount(e.target.value)} required />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="sav-date">달성 예정일</label>
            <input id="sav-date" type="date" className="input" value={targetDate} onChange={(e) => setTargetDate(e.target.value)} />
          </div>
          <Button type="submit" variant="primary" fullWidth>저장</Button>
        </form>
      </Modal>
    </div>
  );
};
