import React from 'react';
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Line,
  LineChart,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import type { CategoryBreakdownItem, MonthlyPoint } from '../../types/domain';
import { formatKRW } from '../../utils/format';
import { EmptyState } from '../ui';

const shortWon = (v: number) => {
  if (Math.abs(v) >= 10000000) return `${(v / 10000000).toFixed(1)}천만`;
  if (Math.abs(v) >= 10000) return `${Math.round(v / 10000)}만`;
  return String(v);
};

export const AssetTrendChart: React.FC<{ data: MonthlyPoint[]; height?: number }> = ({
  data,
  height = 240,
}) => {
  if (data.length === 0) {
    return <EmptyState title="표시할 자산 추이 데이터가 없습니다." />;
  }
  return (
    <div style={{ width: '100%', height }}>
      <ResponsiveContainer width="100%" height="100%">
        <AreaChart data={data} margin={{ top: 10, right: 12, left: 0, bottom: 0 }}>
          <defs>
            <linearGradient id="assetGrad" x1="0" y1="0" x2="0" y2="1">
              <stop offset="5%" stopColor="#0F8A5F" stopOpacity={0.22} />
              <stop offset="95%" stopColor="#0F8A5F" stopOpacity={0.01} />
            </linearGradient>
          </defs>
          <CartesianGrid strokeDasharray="3 3" stroke="#E3E8E5" vertical={false} />
          <XAxis dataKey="label" tick={{ fontSize: 12, fill: '#6F7C75' }} axisLine={false} tickLine={false} />
          <YAxis tickFormatter={shortWon} tick={{ fontSize: 11, fill: '#6F7C75' }} axisLine={false} tickLine={false} width={50} />
          <Tooltip formatter={(val) => [formatKRW(Number(val)), '순자산']} />
          <Area type="monotone" dataKey="assets" stroke="#0F8A5F" strokeWidth={2.5} fill="url(#assetGrad)" />
        </AreaChart>
      </ResponsiveContainer>
    </div>
  );
};

export const IncomeExpenseBarChart: React.FC<{ data: MonthlyPoint[]; height?: number }> = ({
  data,
  height = 240,
}) => {
  if (data.length === 0) {
    return <EmptyState title="표시할 월별 수입·지출 데이터가 없습니다." />;
  }
  return (
    <div style={{ width: '100%', height }}>
      <ResponsiveContainer width="100%" height="100%">
        <BarChart data={data} margin={{ top: 10, right: 12, left: 0, bottom: 0 }}>
          <CartesianGrid strokeDasharray="3 3" stroke="#E3E8E5" vertical={false} />
          <XAxis dataKey="label" tick={{ fontSize: 12, fill: '#6F7C75' }} axisLine={false} tickLine={false} />
          <YAxis tickFormatter={shortWon} tick={{ fontSize: 11, fill: '#6F7C75' }} axisLine={false} tickLine={false} width={50} />
          <Tooltip formatter={(val, name) => [formatKRW(Number(val)), name === 'income' ? '수입' : '지출']} />
          <Bar dataKey="income" name="income" fill="#0F8A5F" radius={[4, 4, 0, 0]} maxBarSize={24} />
          <Bar dataKey="expense" name="expense" fill="#D9383A" radius={[4, 4, 0, 0]} maxBarSize={24} />
        </BarChart>
      </ResponsiveContainer>
    </div>
  );
};

export const MonthlyExpenseLineChart: React.FC<{ data: MonthlyPoint[]; height?: number }> = ({
  data,
  height = 220,
}) => {
  if (data.length === 0) {
    return <EmptyState title="표시할 지출 추이 데이터가 없습니다." />;
  }
  return (
    <div style={{ width: '100%', height }}>
      <ResponsiveContainer width="100%" height="100%">
        <LineChart data={data} margin={{ top: 10, right: 12, left: 0, bottom: 0 }}>
          <CartesianGrid strokeDasharray="3 3" stroke="#E3E8E5" vertical={false} />
          <XAxis dataKey="label" tick={{ fontSize: 12, fill: '#6F7C75' }} axisLine={false} tickLine={false} />
          <YAxis tickFormatter={shortWon} tick={{ fontSize: 11, fill: '#6F7C75' }} axisLine={false} tickLine={false} width={50} />
          <Tooltip formatter={(val) => [formatKRW(Number(val)), '지출']} />
          <Line type="monotone" dataKey="expense" stroke="#D9383A" strokeWidth={2.5} dot={{ r: 3.5 }} />
        </LineChart>
      </ResponsiveContainer>
    </div>
  );
};

export const CategoryDonutChart: React.FC<{ data: CategoryBreakdownItem[]; height?: number }> = ({
  data,
  height = 220,
}) => {
  if (data.length === 0) {
    return <EmptyState title="선택한 기간의 지출 내역이 없습니다." />;
  }
  return (
    <div style={{ width: '100%', height }}>
      <ResponsiveContainer width="100%" height="100%">
        <PieChart>
          <Pie data={data} dataKey="amount" nameKey="name" innerRadius="58%" outerRadius="82%" paddingAngle={2}>
            {data.map((item) => (
              <Cell key={item.categoryId ?? item.name} fill={item.color} />
            ))}
          </Pie>
          <Tooltip formatter={(val) => formatKRW(Number(val))} />
        </PieChart>
      </ResponsiveContainer>
    </div>
  );
};
