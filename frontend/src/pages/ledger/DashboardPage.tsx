import React, { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { AlertTriangle, ArrowRight, Plus } from 'lucide-react';
import { AssetTrendChart, CategoryDonutChart } from '../../components/charts/Charts';
import {
  Badge,
  Button,
  Card,
  EmptyState,
  ErrorState,
  ProgressBar,
  SkeletonBlock,
} from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { Category, DashboardSummary, SavingsGoal } from '../../types/domain';
import { formatKRW, formatSignedKRW } from '../../utils/format';

const calcGoalRate = (current: number, target: number): number => {
  if (target <= 0) return 0;
  return Math.max(0, Math.min(100, Math.round((current * 100) / target)));
};

export const DashboardPage: React.FC = () => {
  const { yearMonth, dataVersion } = useApp();
  const navigate = useNavigate();
  const [data, setData] = useState<DashboardSummary | null>(null);
  const [categories, setCategories] = useState<Category[]>([]);
  const [savingsGoals, setSavingsGoals] = useState<SavingsGoal[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const [summary, cats, goals] = await Promise.all([
        services.dashboard.getDashboard(yearMonth),
        services.categories.list(),
        services.savings.list(),
      ]);
      setData(summary);
      setCategories(cats);
      setSavingsGoals(goals);
    } catch (err) {
      setError(err instanceof Error ? err.message : '대시보드 데이터를 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [yearMonth, dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  if (loading) {
    return (
      <div className="stack-md">
        <Card><SkeletonBlock height={110} /></Card>
        <div className="grid-12">
          <Card className="col-span-8"><SkeletonBlock height={240} /></Card>
          <Card className="col-span-4"><SkeletonBlock height={240} /></Card>
        </div>
      </div>
    );
  }

  if (error || !data) {
    return <ErrorState message={error || '데이터가 없습니다.'} onRetry={load} />;
  }

  const catMap = Object.fromEntries(categories.map((c) => [c.id, c]));
  const accMap = Object.fromEntries(data.accountBalances.map((a) => [a.id, a]));
  const visibleAccounts = data.accountBalances.filter((acc) => acc.isActive && !acc.isHidden);

  return (
    <div className="stack-md">
      {services.isMockMode && (
        <div className="banner banner-warning">
          <span>
            현재 화면은 <strong>개발 환경 Mock 데이터</strong>로 표시됩니다. 실제 은행 API는 연결되어 있지 않습니다.
          </span>
        </div>
      )}

      {/* 1계층: 자산 중심 핵심 히어로 영역 */}
      <Card>
        <div className="row-between" style={{ alignItems: 'flex-start', flexWrap: 'wrap' }}>
          <div>
            <span className="metric-label">총 순자산 (활성 계좌 합계)</span>
            <div className="hero-net-worth">{formatKRW(data.totalNetWorth)}</div>
            <div className="text-muted tabular-nums" style={{ fontSize: 12, marginTop: 6 }}>
              전체 계좌 잔액 {formatKRW(data.totalAccountBalance)}
              {services.isMockMode && ` · 연결 금융기관 ${data.bankSummary.connectedCount}/${data.bankSummary.totalSupported}`}
            </div>
          </div>
          <div className="row-wrap">
            <Button variant="primary" size="sm" onClick={() => navigate('/transactions/new')}>
              <Plus size={14} aria-hidden="true" />
              거래 등록
            </Button>
          </div>
        </div>
        <div className="hero-metrics">
          <div>
            <span className="metric-label">이번 달 수입</span>
            <span className="metric-value text-income">+{formatKRW(data.monthIncome)}</span>
          </div>
          <div>
            <span className="metric-label">이번 달 지출</span>
            <span className="metric-value text-expense">-{formatKRW(data.monthExpense)}</span>
          </div>
          <div>
            <span className="metric-label">이번 달 순수입</span>
            <span className={`metric-value ${data.monthNet >= 0 ? 'text-primary-color' : 'text-expense'}`}>
              {data.monthNet >= 0 ? '+' : ''}{formatKRW(data.monthNet)}
            </span>
          </div>
        </div>
      </Card>

      {/* 2계층: 월별 자산 변화 차트 & 수입·지출 분석 */}
      <div className="grid-12">
        <Card className="col-span-8">
          <div className="card-header">
            <div>
              <h2 className="card-title">월별 자산 변화 추이</h2>
              <p className="card-subtitle">최근 6개월 순자산 흐름</p>
            </div>
            <Link to="/analytics" className="btn-link row" style={{ gap: 2 }}>
              통계 보기 <ArrowRight size={14} aria-hidden="true" />
            </Link>
          </div>
          <AssetTrendChart data={data.assetTrend} height={240} />
        </Card>

        <Card className="col-span-4">
          <div className="card-header">
            <div>
              <h2 className="card-title">카테고리별 지출</h2>
              <p className="card-subtitle">이번 달 상위 소비 항목</p>
            </div>
          </div>
          <CategoryDonutChart data={data.categorySummary} height={155} />
          {data.categorySummary.length > 0 && (
            <div className="stack-sm" style={{ marginTop: 8 }}>
              {data.categorySummary.map((item) => (
                <div className="row-between" key={item.categoryId ?? item.name} style={{ fontSize: 13 }}>
                  <span className="row" style={{ gap: 8 }}>
                    <span className="dot" style={{ background: item.color }} />
                    <span>{item.name}</span>
                  </span>
                  <span className="tabular-nums font-semibold">
                    {formatKRW(item.amount)} <span className="text-muted">({item.percentage}%)</span>
                  </span>
                </div>
              ))}
            </div>
          )}
        </Card>
      </div>

      {/* 3계층: 예산 사용률 & 개별 저축 목표 */}
      <div className="grid-12">
        <Card className="col-span-6">
          <div className="card-header">
            <h2 className="card-title">월간 예산 사용률</h2>
            {data.budget ? (
              <Badge variant={data.budget.usageRate > 100 ? 'danger' : 'success'}>
                {data.budget.usageRate}%
              </Badge>
            ) : (
              <Badge variant="neutral">미설정</Badge>
            )}
          </div>
          {data.budget ? (
            <div className="stack-sm">
              <ProgressBar value={data.budget.usageRate} danger={data.budget.usageRate > 100} />
              <div className="row-between" style={{ fontSize: 13 }}>
                <span className="text-muted tabular-nums">
                  지출 {formatKRW(data.budget.spent)} / 예산 {formatKRW(data.budget.amount)}
                </span>
                <span className={`font-semibold tabular-nums ${data.budget.remaining < 0 ? 'text-expense' : ''}`}>
                  남음 {formatKRW(data.budget.remaining)}
                </span>
              </div>
              <div style={{ textAlign: 'right' }}>
                <Link to="/budgets" className="btn-link">예산 설정</Link>
              </div>
            </div>
          ) : (
            <div className="row-between">
              <span className="text-muted" style={{ fontSize: 13 }}>이번 달 예산이 설정되지 않았습니다.</span>
              <Link to="/budgets" className="btn btn-secondary btn-sm">예산 설정</Link>
            </div>
          )}
        </Card>

        <Card className="col-span-6">
          <div className="card-header">
            <h2 className="card-title">저축 목표</h2>
            <Link to="/savings" className="btn-link">목표 관리</Link>
          </div>
          {savingsGoals.length === 0 ? (
            <EmptyState title="등록된 저축 목표가 없습니다." />
          ) : (
            <div className="stack-sm">
              {savingsGoals.map((goal) => {
                // Match SavingsPage: auto-sync display with active accounts net worth (totalNetWorth).
                // Stored DB goal.currentAmount remains preserved and untouched.
                const syncedCurrent = data.totalNetWorth;
                const rate = calcGoalRate(syncedCurrent, goal.targetAmount);
                return (
                  <div key={goal.id} className="stack-sm" style={{ gap: 6 }}>
                    <div className="row-between" style={{ fontSize: 13 }}>
                      <strong style={{ fontSize: 14 }}>{goal.name}</strong>
                      <Badge variant={rate >= 100 ? 'success' : 'info'}>{rate}%</Badge>
                    </div>
                    <ProgressBar value={rate} />
                    <div className="text-muted tabular-nums" style={{ fontSize: 12 }}>
                      {formatKRW(syncedCurrent)} / {formatKRW(goal.targetAmount)}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </Card>
      </div>

      {/* 4계층: 최근 거래내역 & 계좌/금융기관 상태 */}
      <div className="grid-12">
        <Card className="col-span-7">
          <div className="card-header">
            <h2 className="card-title">최근 거래내역</h2>
            <Link to="/transactions" className="btn-link">전체보기</Link>
          </div>
          {data.recentTransactions.length === 0 ? (
            <EmptyState
              title="이번 달 거래내역이 없습니다."
              description="첫 거래를 등록해 보세요."
              action={
                <div className="row-wrap" style={{ justifyContent: 'center' }}>
                  <Button variant="primary" size="sm" onClick={() => navigate('/transactions/new')}>
                    거래 등록
                  </Button>
                </div>
              }
            />
          ) : (
            <div>
              {data.recentTransactions.map((tx) => {
                const catName = tx.categoryId ? catMap[tx.categoryId]?.name ?? '미분류' : '이체';
                const accText =
                  tx.txType === 'TRANSFER'
                    ? `${accMap[tx.fromAccountId ?? '']?.name ?? '계좌'} → ${accMap[tx.toAccountId ?? '']?.name ?? '계좌'}`
                    : accMap[tx.accountId ?? '']?.name ?? '계좌 없음';
                return (
                  <div
                    key={tx.id}
                    className="tx-list-item"
                    onClick={() => navigate(`/transactions/${tx.id}/edit`)}
                    role="button"
                    tabIndex={0}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter') navigate(`/transactions/${tx.id}/edit`);
                    }}
                  >
                    <div style={{ minWidth: 0 }}>
                      <div className="font-semibold truncate">{tx.title || catName}</div>
                      <div className="text-muted" style={{ fontSize: 12 }}>
                        {tx.txDate} · {catName} · {accText}
                      </div>
                    </div>
                    <div
                      className={`font-bold tabular-nums ${
                        tx.txType === 'INCOME'
                          ? 'text-income'
                          : tx.txType === 'EXPENSE'
                          ? 'text-expense'
                          : 'text-transfer'
                      }`}
                    >
                      {formatSignedKRW(tx.amount, tx.txType)}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </Card>

        <Card className="col-span-5">
          <div className="card-header">
            <h2 className="card-title">계좌 잔액 & 금융기관 상태</h2>
            <Link to="/assets" className="btn-link">전체 계좌</Link>
          </div>
          <div className="stack-sm">
            {visibleAccounts.slice(0, 4).map((acc) => (
              <div
                key={acc.id}
                className="kv-row"
                style={{ cursor: 'pointer', padding: '8px 0' }}
                onClick={() => navigate(`/assets/${acc.id}`)}
                role="button"
                tabIndex={0}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') navigate(`/assets/${acc.id}`);
                }}
              >
                <div>
                  <div className="font-semibold">{acc.name}</div>
                  <div className="text-muted" style={{ fontSize: 12 }}>
                    {acc.bankName
                      ? services.isMockMode
                        ? `${acc.bankName} · Mock`
                        : acc.bankName
                      : acc.accountType}
                  </div>
                </div>
                <strong className="tabular-nums">{formatKRW(acc.balance)}</strong>
              </div>
            ))}
          </div>
          <hr className="divider" />
          <div className="stack-sm">
            <div className="row-between" style={{ fontSize: 13 }}>
              <span className="text-secondary">
                {services.isMockMode ? '연동 금융기관 (Mock)' : '은행 알림 수집'}
              </span>
              {services.isMockMode ? (
                <span className="font-semibold">
                  {data.bankSummary.connectedCount} / {data.bankSummary.totalSupported}
                </span>
              ) : (
                <span className="text-muted" style={{ fontSize: 12 }}>카카오뱅크 우선 검증</span>
              )}
            </div>
            {services.isMockMode && data.bankSummary.issueCount > 0 && (
              <div className="banner banner-warning" style={{ padding: '8px 12px' }}>
                <span className="row" style={{ gap: 6 }}>
                  <AlertTriangle size={16} aria-hidden="true" />
                  재연결이 필요한 기관 {data.bankSummary.issueCount}곳
                </span>
              </div>
            )}
            <div className="row-wrap">
              <Button variant="secondary" size="sm" onClick={() => navigate('/banks')}>
                은행 알림 관리
              </Button>
              <Button variant="outline" size="sm" onClick={() => navigate('/settings/security')}>
                기기 관리
              </Button>
            </div>
          </div>
        </Card>
      </div>
    </div>
  );
};
