import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  AssetTrendChart,
  CategoryDonutChart,
  IncomeExpenseBarChart,
  MonthlyExpenseLineChart,
} from '../../components/charts/Charts';
import { Card, ErrorState, PageHeader, SkeletonBlock } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { StatisticsSummary } from '../../types/domain';
import { formatKRW } from '../../utils/format';

export const AnalyticsPage: React.FC = () => {
  const { yearMonth, dataVersion } = useApp();
  const navigate = useNavigate();
  const [data, setData] = useState<StatisticsSummary | null>(null);
  const [period, setPeriod] = useState<'6M' | '12M'>('6M');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      setData(await services.statistics.getSummary(yearMonth));
    } catch (err) {
      setError(err instanceof Error ? err.message : '통계를 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [yearMonth, dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  if (loading) return <Card><SkeletonBlock height={320} /></Card>;
  if (error || !data) return <ErrorState message={error || '통계 데이터가 없습니다.'} onRetry={load} />;

  const series = period === '6M' ? data.last6Months : data.last12Months;

  return (
    <div className="stack-md">
      <PageHeader
        title="통계 및 분석"
        description="월간·연간 수입, 지출, 저축률, 자산 추이를 분석합니다."
        actions={
          <div className="segmented" style={{ width: 180 }}>
            <button type="button" className={`seg-btn ${period === '6M' ? 'active' : ''}`} onClick={() => setPeriod('6M')}>
              6개월
            </button>
            <button type="button" className={`seg-btn ${period === '12M' ? 'active' : ''}`} onClick={() => setPeriod('12M')}>
              12개월
            </button>
          </div>
        }
      />

      <Card>
        <div className="grid-4" style={{ gridTemplateColumns: 'repeat(auto-fit, minmax(140px, 1fr))' }}>
          <div><span className="metric-label">총수입</span><strong className="metric-value text-income">{formatKRW(data.monthIncome)}</strong></div>
          <div><span className="metric-label">총지출</span><strong className="metric-value text-expense">{formatKRW(data.monthExpense)}</strong></div>
          <div><span className="metric-label">순수입</span><strong className="metric-value">{formatKRW(data.monthNet)}</strong></div>
          <div><span className="metric-label">저축률</span><strong className="metric-value text-primary-color">{data.savingRate}%</strong></div>
          <div>
            <span className="metric-label">전월 대비 지출</span>
            <strong className={`metric-value ${data.momExpenseDiff > 0 ? 'text-expense' : 'text-income'}`}>
              {data.momExpenseDiff >= 0 ? '+' : ''}{formatKRW(data.momExpenseDiff)}
            </strong>
          </div>
          <div><span className="metric-label">연간 수입</span><strong className="metric-value">{formatKRW(data.yearIncome)}</strong></div>
          <div><span className="metric-label">연간 지출</span><strong className="metric-value">{formatKRW(data.yearExpense)}</strong></div>
        </div>
      </Card>

      <div className="grid-12">
        <Card className="col-span-6">
          <div className="card-header"><h2 className="card-title">월별 수입·지출 비교</h2></div>
          <IncomeExpenseBarChart data={series} />
        </Card>
        <Card className="col-span-6">
          <div className="card-header"><h2 className="card-title">월별 자산 변화 추이</h2></div>
          <AssetTrendChart data={series} />
        </Card>
      </div>

      <div className="grid-12">
        <Card className="col-span-6">
          <div className="card-header"><h2 className="card-title">카테고리별 지출</h2></div>
          <CategoryDonutChart data={data.expenseCategories} />
          <div style={{ marginTop: 8 }}>
            {data.expenseCategories.map((c) => (
              <div
                key={c.categoryId ?? c.name}
                className="kv-row"
                style={{ cursor: 'pointer', padding: '8px 0' }}
                onClick={() => navigate(c.categoryId ? `/transactions?categoryId=${c.categoryId}&type=EXPENSE` : '/transactions?type=EXPENSE')}
                role="button"
                tabIndex={0}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') navigate('/transactions?type=EXPENSE');
                }}
              >
                <span className="row" style={{ gap: 8 }}>
                  <span className="dot" style={{ background: c.color }} />
                  <span>{c.name} ({c.percentage}%)</span>
                </span>
                <strong className="tabular-nums">{formatKRW(c.amount)}</strong>
              </div>
            ))}
          </div>
        </Card>
        <Card className="col-span-6">
          <div className="card-header"><h2 className="card-title">월별 지출 변화 (선 그래프)</h2></div>
          <MonthlyExpenseLineChart data={series} height={240} />
        </Card>
      </div>
    </div>
  );
};
