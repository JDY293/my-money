import React, { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ArrowLeft, Plus, RefreshCw } from 'lucide-react';
import { Badge, Button, Card, EmptyState, ErrorState, PageHeader, SkeletonBlock } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { Account, Transaction } from '../../types/domain';
import { formatDateTime, formatKRW, formatSignedKRW } from '../../utils/format';

export const AccountDetailPage: React.FC = () => {
  const { accountId } = useParams();
  const navigate = useNavigate();
  const { dataVersion } = useApp();
  const [account, setAccount] = useState<Account | null>(null);
  const [transactions, setTransactions] = useState<Transaction[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!accountId) return;
    setLoading(true);
    Promise.all([
      services.accounts.getById(accountId),
      services.transactions.list({ accountId }),
    ])
      .then(([acc, txs]) => {
        if (!acc) setError('계좌를 찾을 수 없습니다.');
        else {
          setAccount(acc);
          setTransactions(txs);
        }
      })
      .catch((err) => setError(err instanceof Error ? err.message : '조회에 실패했습니다.'))
      .finally(() => setLoading(false));
  }, [accountId, dataVersion]);

  if (loading) return <Card><SkeletonBlock height={240} /></Card>;
  if (error || !account) {
    return <ErrorState title="계좌 정보 없음" message={error || '존재하지 않는 계좌입니다.'} onRetry={() => navigate('/assets')} />;
  }

  return (
    <div className="stack-md">
      <PageHeader
        title={account.name}
        description={`${account.accountType}${account.maskedAccountNumber ? ` · ${account.maskedAccountNumber}` : ''}`}
        actions={
          <>
            <Link to="/assets" className="btn btn-outline btn-sm">
              <ArrowLeft size={14} aria-hidden="true" />
              목록
            </Link>
            {account.bankConnectionId && (
              <Button variant="secondary" size="sm" onClick={() => navigate('/banks/sync')}>
                <RefreshCw size={14} aria-hidden="true" />
                동기화 관리
              </Button>
            )}
            <Button variant="primary" size="sm" onClick={() => navigate('/transactions/new')}>
              <Plus size={14} aria-hidden="true" />
              거래 등록
            </Button>
          </>
        }
      />

      <Card>
        <div className="row-between" style={{ flexWrap: 'wrap' }}>
          <div>
            <span className="metric-label">현재 잔액</span>
            <div className="hero-net-worth">{formatKRW(account.balance)}</div>
          </div>
          <div className="stack-sm" style={{ alignItems: 'flex-end' }}>
            <Badge variant={account.isActive ? 'success' : 'neutral'}>
              {account.isActive ? '활성' : '비활성'}
            </Badge>
            <span className="text-muted" style={{ fontSize: 12 }}>
              초기 잔액 {formatKRW(account.initialBalance)}
            </span>
            {account.lastSyncedAt && (
              <span className="text-muted" style={{ fontSize: 12 }}>
                마지막 동기화: {formatDateTime(account.lastSyncedAt)}
              </span>
            )}
          </div>
        </div>
      </Card>

      <Card>
        <div className="card-header">
          <h2 className="card-title">이 계좌의 거래내역 ({transactions.length}건)</h2>
        </div>
        {transactions.length === 0 ? (
          <EmptyState title="이 계좌에 기록된 거래가 없습니다." />
        ) : (
          transactions.map((tx) => (
            <div
              key={tx.id}
              className="tx-list-item"
              onClick={() => navigate(`/transactions/${tx.id}/edit`)}
            >
              <div>
                <div className="font-semibold">{tx.title || (tx.txType === 'TRANSFER' ? '이체' : '거래')}</div>
                <div className="text-muted" style={{ fontSize: 12 }}>{tx.txDate}</div>
              </div>
              <strong
                className={`tabular-nums ${
                  tx.txType === 'INCOME' ? 'text-income' : tx.txType === 'EXPENSE' ? 'text-expense' : 'text-transfer'
                }`}
              >
                {formatSignedKRW(tx.amount, tx.txType)}
              </strong>
            </div>
          ))
        )}
      </Card>
    </div>
  );
};
