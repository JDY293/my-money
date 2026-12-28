import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Download, Filter, Plus, RefreshCw, Search, Upload } from 'lucide-react';
import {
  Badge,
  Button,
  Card,
  Drawer,
  EmptyState,
  ErrorState,
  Modal,
  PageHeader,
  SkeletonBlock,
} from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import { apiRequest } from '../../services/api/httpClient';
import type { Account, Category, Transaction, TxType } from '../../types/domain';
import { downloadTextFile, formatDateTime, formatKRW, formatSignedKRW, getTodayKST } from '../../utils/format';

interface NotificationIngestStatus {
  enabled: boolean;
  activeDeviceCount: number;
  ingestedTransactionCount: number;
  lastDeviceSeenAt: string | null;
}

export const TransactionsPage: React.FC = () => {
  const { yearMonth, dataVersion, bumpDataVersion, showToast } = useApp();
  const navigate = useNavigate();
  const [params] = useSearchParams();

  const [items, setItems] = useState<Transaction[]>([]);
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [categories, setCategories] = useState<Category[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const [query, setQuery] = useState('');
  const [txType, setTxType] = useState<'ALL' | TxType>((params.get('type') as TxType) || 'ALL');
  const [categoryId, setCategoryId] = useState(params.get('categoryId') || 'ALL');
  const [accountId, setAccountId] = useState(params.get('accountId') || 'ALL');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');

  const [selectedTx, setSelectedTx] = useState<Transaction | null>(null);
  const [filterSheetOpen, setFilterSheetOpen] = useState(false);
  const [ingestStatus, setIngestStatus] = useState<NotificationIngestStatus | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const [txs, accs, cats] = await Promise.all([
        services.transactions.list({
          yearMonth,
          from: fromDate || undefined,
          to: toDate || undefined,
          txType,
          categoryId,
          accountId,
          query,
        }),
        services.accounts.list(),
        services.categories.list(),
      ]);
      setItems(txs);
      setAccounts(accs);
      setCategories(cats);
      if (!services.isMockMode) {
        apiRequest<NotificationIngestStatus>('/notification-ingest/status')
          .then(setIngestStatus)
          .catch(() => setIngestStatus(null));
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : '거래내역을 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [yearMonth, fromDate, toDate, txType, categoryId, accountId, query, dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  const catMap = Object.fromEntries(categories.map((c) => [c.id, c]));
  const accMap = Object.fromEntries(accounts.map((a) => [a.id, a]));

  const totalIncome = items
    .filter((t) => t.txType === 'INCOME' && t.txStatus !== 'CANCELED')
    .reduce((s, t) => s + t.amount, 0);
  const totalExpense = items
    .filter((t) => t.txType === 'EXPENSE' && t.txStatus !== 'CANCELED')
    .reduce((s, t) => s + t.amount, 0);

  const resetFilters = () => {
    setQuery('');
    setTxType('ALL');
    setCategoryId('ALL');
    setAccountId('ALL');
    setFromDate('');
    setToDate('');
  };

  const handleExportCsv = async () => {
    const csv = await services.transactions.exportCsv({
      yearMonth,
      from: fromDate || undefined,
      to: toDate || undefined,
      txType,
      categoryId,
      accountId,
      query,
    });
    downloadTextFile(csv, `MY-MONEY-transactions-${getTodayKST()}.csv`, 'text/csv;charset=utf-8;');
    showToast('CSV 파일이 다운로드되었습니다.', 'success');
  };

  const handleDelete = async (id: string) => {
    if (!window.confirm('이 거래내역을 삭제할까요?')) return;
    await services.transactions.remove(id);
    setSelectedTx(null);
    bumpDataVersion();
    showToast('거래가 삭제되었습니다.', 'success');
  };

  const groupedByDate = items.reduce<Record<string, Transaction[]>>((acc, tx) => {
    if (!acc[tx.txDate]) acc[tx.txDate] = [];
    acc[tx.txDate].push(tx);
    return acc;
  }, {});

  const sourceLabel = (s: Transaction['sourceType']) => {
    if (s === 'EXCEL_IMPORT') return <Badge variant="info">엑셀</Badge>;
    if (s === 'BANK_API') return <Badge variant="success">은행</Badge>;
    if (s === 'ANDROID_NOTIFICATION') return <Badge variant="info">Android 알림</Badge>;
    if (s === 'RECURRING') return <Badge variant="warning">반복</Badge>;
    return <Badge variant="neutral">수동</Badge>;
  };

  const categorySourceBadge = (tx: Transaction) => {
    if (tx.txType === 'TRANSFER') return null;
    if (tx.categorySource === 'AUTO') return <Badge variant="info">자동 분류</Badge>;
    return <Badge variant="neutral">직접 수정</Badge>;
  };

  const txStatusBadge = (status?: Transaction['txStatus']) => {
    if (status === 'CANCELED') return <Badge variant="danger">취소</Badge>;
    if (status === 'CORRECTED') return <Badge variant="warning">정정</Badge>;
    return null;
  };

  const filterFormBody = (
    <div className="stack-sm">
      <div className="field">
        <label className="field-label" htmlFor="filter-cat">카테고리</label>
        <select id="filter-cat" className="select" value={categoryId} onChange={(e) => setCategoryId(e.target.value)}>
          <option value="ALL">전체 카테고리</option>
          {categories.map((c) => (
            <option key={c.id} value={c.id}>
              {c.name} ({c.txType === 'INCOME' ? '수입' : '지출'})
            </option>
          ))}
        </select>
      </div>
      <div className="field">
        <label className="field-label" htmlFor="filter-acc">계좌</label>
        <select id="filter-acc" className="select" value={accountId} onChange={(e) => setAccountId(e.target.value)}>
          <option value="ALL">전체 계좌</option>
          {accounts.map((a) => (
            <option key={a.id} value={a.id}>{a.name}</option>
          ))}
        </select>
      </div>
      <div className="grid-2">
        <div className="field">
          <label className="field-label" htmlFor="filter-from">시작일</label>
          <input id="filter-from" type="date" className="input" value={fromDate} onChange={(e) => setFromDate(e.target.value)} />
        </div>
        <div className="field">
          <label className="field-label" htmlFor="filter-to">종료일</label>
          <input id="filter-to" type="date" className="input" value={toDate} onChange={(e) => setToDate(e.target.value)} />
        </div>
      </div>
      <div className="row" style={{ justifyContent: 'flex-end', marginTop: 8 }}>
        <Button variant="outline" size="sm" onClick={resetFilters}>초기화</Button>
        <Button variant="primary" size="sm" onClick={() => setFilterSheetOpen(false)}>적용</Button>
      </div>
    </div>
  );

  return (
    <div className="stack-md">
      <PageHeader
        title="거래내역"
        description="수입·지출·이체 내역을 검색하고 필터링합니다."
        actions={
          <>
            <Button
              variant="outline"
              size="sm"
              onClick={() => {
                bumpDataVersion();
                showToast('거래내역과 통계를 새로고침했습니다.', 'success');
              }}
            >
              <RefreshCw size={14} aria-hidden="true" />
              새로고침
            </Button>
            <Button variant="outline" size="sm" onClick={() => navigate('/transactions/import')}>
              <Upload size={14} aria-hidden="true" />
              엑셀 가져오기
            </Button>
            <Button variant="outline" size="sm" onClick={handleExportCsv}>
              <Download size={14} aria-hidden="true" />
              CSV 내보내기
            </Button>
            <Button variant="primary" size="sm" onClick={() => navigate('/transactions/new')}>
              <Plus size={14} aria-hidden="true" />
              거래 등록
            </Button>
          </>
        }
      />

      {/* Android Auto-Collection Sync Status */}
      {ingestStatus && (ingestStatus.activeDeviceCount > 0 || ingestStatus.ingestedTransactionCount > 0) && (
        <div className="banner banner-info row-between" style={{ flexWrap: 'wrap', gap: 8 }}>
          <div style={{ fontSize: 13 }}>
            <strong>Android 알림 자동 수집: </strong>
            활성 기기 {ingestStatus.activeDeviceCount}대 · 누적 {ingestStatus.ingestedTransactionCount}건
            {ingestStatus.lastDeviceSeenAt && ` · 마지막 수신 ${formatDateTime(ingestStatus.lastDeviceSeenAt)}`}
          </div>
          <Button variant="outline" size="sm" onClick={() => navigate('/settings/security')}>
            기기 관리
          </Button>
        </div>
      )}

      {/* Filter Bar */}
      <Card>
        <div className="stack-sm">
          <div className="row" style={{ gap: 8 }}>
            <div style={{ position: 'relative', flex: 1 }}>
              <Search
                size={16}
                color="var(--text-muted)"
                style={{ position: 'absolute', left: 12, top: '50%', transform: 'translateY(-50%)' }}
                aria-hidden="true"
              />
              <input
                type="search"
                className="input"
                style={{ paddingLeft: 36 }}
                placeholder="거래 내용·메모 검색"
                aria-label="거래 내용 및 메모 검색"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
              />
            </div>
            <Button variant="outline" className="mobile-only" onClick={() => setFilterSheetOpen(true)}>
              <Filter size={16} aria-hidden="true" />
              필터
            </Button>
          </div>

          <div className="pc-only">
            <div className="row-wrap" style={{ gap: 8 }}>
              <select className="select input-sm" style={{ width: 160 }} aria-label="카테고리 필터" value={categoryId} onChange={(e) => setCategoryId(e.target.value)}>
                <option value="ALL">전체 카테고리</option>
                {categories.map((c) => (
                  <option key={c.id} value={c.id}>{c.name}</option>
                ))}
              </select>
              <select className="select input-sm" style={{ width: 150 }} aria-label="계좌 필터" value={accountId} onChange={(e) => setAccountId(e.target.value)}>
                <option value="ALL">전체 계좌</option>
                {accounts.map((a) => (
                  <option key={a.id} value={a.id}>{a.name}</option>
                ))}
              </select>
              <input type="date" className="input input-sm" style={{ width: 150 }} aria-label="시작일" value={fromDate} onChange={(e) => setFromDate(e.target.value)} />
              <span className="text-muted">~</span>
              <input type="date" className="input input-sm" style={{ width: 150 }} aria-label="종료일" value={toDate} onChange={(e) => setToDate(e.target.value)} />
              <Button variant="ghost" size="sm" onClick={resetFilters}>필터 초기화</Button>
            </div>
          </div>

          <div className="row-between" style={{ flexWrap: 'wrap', gap: 8 }}>
            <div className="chip-group">
              {([
                { value: 'ALL', label: '전체' },
                { value: 'INCOME', label: '수입' },
                { value: 'EXPENSE', label: '지출' },
                { value: 'TRANSFER', label: '이체' },
              ] as const).map((chip) => (
                <button
                  key={chip.value}
                  type="button"
                  className={`chip ${txType === chip.value ? 'active' : ''}`}
                  onClick={() => setTxType(chip.value)}
                >
                  {chip.label}
                </button>
              ))}
            </div>
            <div className="row" style={{ fontSize: 13 }}>
              <span className="text-muted">{items.length}건</span>
              <span className="text-income font-semibold tabular-nums">+{formatKRW(totalIncome)}</span>
              <span className="text-expense font-semibold tabular-nums">-{formatKRW(totalExpense)}</span>
            </div>
          </div>
        </div>
      </Card>

      {/* Results */}
      {loading ? (
        <Card><SkeletonBlock height={200} /></Card>
      ) : error ? (
        <ErrorState message={error} onRetry={load} />
      ) : items.length === 0 ? (
        <Card>
          <EmptyState
            title="조건에 맞는 거래내역이 없습니다."
            description="필터를 초기화하거나 새 거래를 등록해 보세요."
            action={
              <div className="row-wrap" style={{ justifyContent: 'center' }}>
                <Button variant="outline" size="sm" onClick={resetFilters}>필터 초기화</Button>
                <Button variant="primary" size="sm" onClick={() => navigate('/transactions/new')}>거래 등록</Button>
              </div>
            }
          />
        </Card>
      ) : (
        <>
          {/* PC Data Table */}
          <div className="pc-only table-wrap">
            <table className="table">
              <thead>
                <tr>
                  <th>날짜</th>
                  <th>유형</th>
                  <th>거래 내용</th>
                  <th>카테고리</th>
                  <th>계좌</th>
                  <th>출처</th>
                  <th className="text-right">금액</th>
                </tr>
              </thead>
              <tbody>
                {items.map((tx) => (
                  <tr key={tx.id} className="clickable" onClick={() => setSelectedTx(tx)}>
                    <td className="tabular-nums text-secondary">{tx.txDate}</td>
                    <td>
                      {tx.txType === 'INCOME' ? '수입' : tx.txType === 'EXPENSE' ? '지출' : '이체'}
                    </td>
                    <td>
                      <div className="row" style={{ gap: 6 }}>
                        <span className="font-semibold">{tx.title || '-'}</span>
                        {txStatusBadge(tx.txStatus)}
                      </div>
                      {tx.memo && <div className="text-muted" style={{ fontSize: 12 }}>{tx.memo}</div>}
                    </td>
                    <td>
                      <div className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
                        <span>{tx.txType === 'TRANSFER' ? '-' : catMap[tx.categoryId ?? '']?.name ?? '미분류'}</span>
                        {categorySourceBadge(tx)}
                      </div>
                    </td>
                    <td>
                      {tx.txType === 'TRANSFER'
                        ? `${accMap[tx.fromAccountId ?? '']?.name ?? '삭제됨'} → ${accMap[tx.toAccountId ?? '']?.name ?? '삭제됨'}`
                        : accMap[tx.accountId ?? '']?.name ?? '계좌 없음'}
                    </td>
                    <td>{sourceLabel(tx.sourceType)}</td>
                    <td
                      className={`text-right font-bold tabular-nums ${
                        tx.txStatus === 'CANCELED'
                          ? 'text-muted'
                          : tx.txType === 'INCOME'
                          ? 'text-income'
                          : tx.txType === 'EXPENSE'
                          ? 'text-expense'
                          : 'text-transfer'
                      }`}
                      style={tx.txStatus === 'CANCELED' ? { textDecoration: 'line-through' } : undefined}
                    >
                      {formatSignedKRW(tx.amount, tx.txType)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {/* Mobile Grouped List */}
          <div className="mobile-only stack-sm">
            {Object.entries(groupedByDate)
              .sort(([a], [b]) => b.localeCompare(a))
              .map(([date, list]) => {
                const dayExp = list
                  .filter((t) => t.txType === 'EXPENSE' && t.txStatus !== 'CANCELED')
                  .reduce((s, t) => s + t.amount, 0);
                const dayInc = list
                  .filter((t) => t.txType === 'INCOME' && t.txStatus !== 'CANCELED')
                  .reduce((s, t) => s + t.amount, 0);
                return (
                  <Card key={date}>
                    <div className="row-between" style={{ paddingBottom: 8, borderBottom: '1px solid var(--border-divider)', fontSize: 12 }}>
                      <strong className="tabular-nums text-secondary">{date}</strong>
                      <span className="tabular-nums">
                        {dayInc > 0 && <span className="text-income">+{formatKRW(dayInc)} </span>}
                        {dayExp > 0 && <span className="text-expense">-{formatKRW(dayExp)}</span>}
                      </span>
                    </div>
                    {list.map((tx) => (
                      <div key={tx.id} className="tx-list-item" onClick={() => setSelectedTx(tx)}>
                        <div style={{ minWidth: 0 }}>
                          <div className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
                            <span className="font-semibold truncate">{tx.title || '거래'}</span>
                            {txStatusBadge(tx.txStatus)}
                            {tx.sourceType === 'ANDROID_NOTIFICATION' && sourceLabel(tx.sourceType)}
                          </div>
                          <div className="text-muted" style={{ fontSize: 12 }}>
                            {tx.txType === 'TRANSFER'
                              ? `${accMap[tx.fromAccountId ?? '']?.name ?? ''} → ${accMap[tx.toAccountId ?? '']?.name ?? ''}`
                              : `${catMap[tx.categoryId ?? '']?.name ?? '미분류'} · ${accMap[tx.accountId ?? '']?.name ?? '계좌 없음'}`}
                          </div>
                        </div>
                        <span
                          className={`font-bold tabular-nums ${
                            tx.txStatus === 'CANCELED'
                              ? 'text-muted'
                              : tx.txType === 'INCOME'
                              ? 'text-income'
                              : tx.txType === 'EXPENSE'
                              ? 'text-expense'
                              : 'text-transfer'
                          }`}
                          style={tx.txStatus === 'CANCELED' ? { textDecoration: 'line-through' } : undefined}
                        >
                          {formatSignedKRW(tx.amount, tx.txType)}
                        </span>
                      </div>
                    ))}
                  </Card>
                );
              })}
          </div>
        </>
      )}

      {/* Detail Drawer */}
      <Drawer open={Boolean(selectedTx)} title="거래 상세 정보" onClose={() => setSelectedTx(null)}>
        {selectedTx && (
          <div className="stack-md" style={{ flex: 1 }}>
            <div>
              <div className="text-muted" style={{ fontSize: 12 }}>금액</div>
              <div
                className={`tabular-nums font-bold ${
                  selectedTx.txType === 'INCOME' ? 'text-income' : selectedTx.txType === 'EXPENSE' ? 'text-expense' : ''
                }`}
                style={{ fontSize: 28 }}
              >
                {formatSignedKRW(selectedTx.amount, selectedTx.txType)}
              </div>
            </div>
            <div>
              <div className="kv-row"><span className="text-muted">날짜</span><strong className="tabular-nums">{selectedTx.txDate}</strong></div>
              <div className="kv-row"><span className="text-muted">유형</span><strong>{selectedTx.txType === 'INCOME' ? '수입' : selectedTx.txType === 'EXPENSE' ? '지출' : '이체'}</strong></div>
              <div className="kv-row"><span className="text-muted">거래 내용</span><strong>{selectedTx.title || '-'}</strong></div>
              <div className="kv-row"><span className="text-muted">카테고리</span><strong>{selectedTx.txType === 'TRANSFER' ? '-' : catMap[selectedTx.categoryId ?? '']?.name ?? '미분류'}</strong></div>
              <div className="kv-row"><span className="text-muted">출처</span>{sourceLabel(selectedTx.sourceType)}</div>
              <div className="kv-row"><span className="text-muted">분류 방식</span>{categorySourceBadge(selectedTx) ?? <span>-</span>}</div>
              <div className="kv-row"><span className="text-muted">거래 상태</span>{txStatusBadge(selectedTx.txStatus) ?? <Badge variant="success">정상</Badge>}</div>
              {selectedTx.originalTxId && (
                <div className="kv-row"><span className="text-muted">원거래 ID</span><span className="tabular-nums" style={{ fontSize: 12 }}>{selectedTx.originalTxId}</span></div>
              )}
              <div className="kv-row"><span className="text-muted">메모</span><span>{selectedTx.memo || '-'}</span></div>
            </div>
            <div className="row" style={{ marginTop: 'auto' }}>
              <Button variant="primary" fullWidth onClick={() => navigate(`/transactions/${selectedTx.id}/edit`)}>
                수정하기
              </Button>
              <Button variant="danger" onClick={() => handleDelete(selectedTx.id)}>
                삭제
              </Button>
            </div>
          </div>
        )}
      </Drawer>

      {/* Mobile Filter Sheet */}
      <Modal open={filterSheetOpen} title="상세 필터" onClose={() => setFilterSheetOpen(false)}>
        {filterFormBody}
      </Modal>
    </div>
  );
};
