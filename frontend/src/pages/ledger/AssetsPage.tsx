import React, { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Building2, Plus } from 'lucide-react';
import {
  Badge,
  Button,
  Card,
  EmptyState,
  ErrorState,
  Modal,
  PageHeader,
  SkeletonBlock,
} from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { Account } from '../../types/domain';
import { formatDateTime, formatKRW } from '../../utils/format';

export const AssetsPage: React.FC = () => {
  const navigate = useNavigate();
  const { dataVersion, bumpDataVersion, showToast } = useApp();
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [showHidden, setShowHidden] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<Account | null>(null);
  const [name, setName] = useState('');
  const [accountType, setAccountType] = useState('입출금 통장');
  const [initialBalance, setInitialBalance] = useState('0');
  const [saving, setSaving] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      setAccounts(await services.accounts.list());
    } catch (err) {
      setError(err instanceof Error ? err.message : '계좌 정보를 불러오지 못했습니다.');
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
    setAccountType('입출금 통장');
    setInitialBalance('0');
    setModalOpen(true);
  };

  const openEdit = (acc: Account) => {
    setEditing(acc);
    setName(acc.name);
    setAccountType(acc.accountType);
    setInitialBalance(String(acc.initialBalance));
    setModalOpen(true);
  };

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim()) return;
    setSaving(true);
    try {
      const payload = {
        name: name.trim(),
        accountType,
        initialBalance: Math.round(Number(initialBalance) || 0),
      };
      if (editing) {
        await services.accounts.update(editing.id, payload);
        showToast('계좌가 수정되었습니다.', 'success');
      } else {
        await services.accounts.create(payload);
        showToast('계좌가 추가되었습니다.', 'success');
      }
      setModalOpen(false);
      bumpDataVersion();
    } finally {
      setSaving(false);
    }
  };

  const toggleActive = async (acc: Account) => {
    await services.accounts.setActive(acc.id, !acc.isActive);
    bumpDataVersion();
    showToast(acc.isActive ? '계좌가 비활성화되었습니다.' : '계좌가 활성화되었습니다.', 'default');
  };

  const toggleHidden = async (acc: Account) => {
    const next = !acc.isHidden;
    await services.accounts.setHidden(acc.id, next);
    bumpDataVersion();
    showToast(next ? '계좌가 숨김 처리되었습니다.' : '계좌가 다시 표시됩니다.', 'default');
  };

  const totalAssets = accounts.filter((a) => a.isActive).reduce((s, a) => s + a.balance, 0);
  const hiddenCount = accounts.filter((a) => a.isHidden).length;
  const visibleAccounts = showHidden ? accounts : accounts.filter((a) => !a.isHidden);

  return (
    <div className="stack-md">
      <PageHeader
        title="자산 및 계좌 관리"
        description="수동 계좌와 금융기관 연동 계좌의 잔액을 통합 관리합니다."
        actions={
          <>
            <Button variant="outline" size="sm" onClick={() => navigate('/banks')}>
              <Building2 size={14} aria-hidden="true" />
              은행 계좌 연동
            </Button>
            <Button variant="primary" size="sm" onClick={openCreate}>
              <Plus size={14} aria-hidden="true" />
              계좌 추가
            </Button>
          </>
        }
      />

      <Card>
        <span className="metric-label">총 순자산 (활성 계좌 합계 · 숨김 계좌 포함 · 이체 중복 제외)</span>
        <div className="hero-net-worth">{formatKRW(totalAssets)}</div>
        <div className="row-wrap" style={{ marginTop: 12 }}>
          <Link to="/savings" className="btn btn-secondary btn-sm">저축 목표 관리</Link>
          <Link to="/recurring" className="btn btn-outline btn-sm">반복 거래 관리</Link>
          {hiddenCount > 0 && (
            <Button variant="outline" size="sm" onClick={() => setShowHidden((v) => !v)}>
              {showHidden ? '숨김 계좌 접기' : `숨김 계좌 보기 (${hiddenCount})`}
            </Button>
          )}
        </div>
      </Card>

      {loading ? (
        <Card><SkeletonBlock height={180} /></Card>
      ) : error ? (
        <ErrorState message={error} onRetry={load} />
      ) : visibleAccounts.length === 0 ? (
        <Card>
          <EmptyState
            title={hiddenCount > 0 ? '표시 중인 계좌가 없습니다.' : '등록된 계좌가 없습니다.'}
            action={
              hiddenCount > 0 ? (
                <Button variant="outline" size="sm" onClick={() => setShowHidden(true)}>
                  숨김 계좌 보기 ({hiddenCount})
                </Button>
              ) : (
                <Button variant="primary" size="sm" onClick={openCreate}>첫 계좌 추가</Button>
              )
            }
          />
        </Card>
      ) : (
        <div className="grid-3">
          {visibleAccounts.map((acc) => (
            <Card key={acc.id} className="stack-sm">
              <div className="row-between" style={{ alignItems: 'flex-start' }}>
                <div>
                  <div className="row" style={{ gap: 6 }}>
                    <strong style={{ fontSize: 15 }}>{acc.name}</strong>
                    {!acc.isActive && <Badge variant="neutral">비활성</Badge>}
                    {acc.isHidden && <Badge variant="warning">숨김</Badge>}
                  </div>
                  <div className="text-muted" style={{ fontSize: 12, marginTop: 2 }}>
                    {acc.accountType} · 초기 {formatKRW(acc.initialBalance)}
                  </div>
                </div>
                {acc.bankName ? (
                  services.isMockMode ? (
                    <Badge variant="warning">{acc.bankName} (Mock)</Badge>
                  ) : (
                    <Badge variant="info">{acc.bankName}</Badge>
                  )
                ) : (
                  <Badge variant="neutral">수동</Badge>
                )}
              </div>
              <div className="font-bold tabular-nums" style={{ fontSize: 22 }}>
                {formatKRW(acc.balance)}
              </div>
              {acc.lastSyncedAt && (
                <div className="text-muted" style={{ fontSize: 11 }}>
                  마지막 동기화: {formatDateTime(acc.lastSyncedAt)}
                </div>
              )}
              <div className="row-wrap" style={{ marginTop: 4 }}>
                <Button variant="secondary" size="sm" onClick={() => navigate(`/assets/${acc.id}`)}>
                  상세보기
                </Button>
                <Button variant="outline" size="sm" onClick={() => openEdit(acc)}>
                  수정
                </Button>
                <Button variant="ghost" size="sm" onClick={() => toggleActive(acc)}>
                  {acc.isActive ? '비활성화' : '활성화'}
                </Button>
                <Button variant="ghost" size="sm" onClick={() => toggleHidden(acc)}>
                  {acc.isHidden ? '표시' : '숨기기'}
                </Button>
              </div>
            </Card>
          ))}
        </div>
      )}

      <Modal open={modalOpen} title={editing ? '계좌 수정' : '계좌 추가'} onClose={() => setModalOpen(false)}>
        <form className="stack-md" onSubmit={handleSave}>
          <div className="field">
            <label className="field-label" htmlFor="acc-name">계좌명</label>
            <input id="acc-name" className="input" value={name} onChange={(e) => setName(e.target.value)} required />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="acc-type">계좌 유형</label>
            <select id="acc-type" className="select" value={accountType} onChange={(e) => setAccountType(e.target.value)}>
              {['현금', '입출금 통장', '저축·예금', '기타 자산'].map((t) => (
                <option key={t} value={t}>{t}</option>
              ))}
            </select>
          </div>
          <div className="field">
            <label className="field-label" htmlFor="acc-init">초기 잔액 (원)</label>
            <input id="acc-init" type="number" className="input tabular-nums" value={initialBalance} onChange={(e) => setInitialBalance(e.target.value)} required />
          </div>
          <Button type="submit" variant="primary" fullWidth loading={saving}>저장</Button>
        </form>
      </Modal>
    </div>
  );
};
