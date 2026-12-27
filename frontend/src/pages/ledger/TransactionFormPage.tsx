import React, { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { Badge, Button, Card, ErrorState, PageHeader, SkeletonBlock } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { Account, Category, SourceType, TxType } from '../../types/domain';
import { formatAmountInput, getTodayKST, parseAmountInput } from '../../utils/format';

export const TransactionFormPage: React.FC = () => {
  const { id } = useParams();
  const isEdit = Boolean(id);
  const navigate = useNavigate();
  const { bumpDataVersion, showToast } = useApp();

  const [accounts, setAccounts] = useState<Account[]>([]);
  const [categories, setCategories] = useState<Category[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');

  const [txType, setTxType] = useState<TxType>('EXPENSE');
  const [amountText, setAmountText] = useState('');
  const [txDate, setTxDate] = useState(getTodayKST());
  const [categoryId, setCategoryId] = useState('');
  const [accountId, setAccountId] = useState('');
  const [toAccountId, setToAccountId] = useState('');
  const [title, setTitle] = useState('');
  const [memo, setMemo] = useState('');
  const [sourceType, setSourceType] = useState<SourceType>('MANUAL');
  const [hasImportHash, setHasImportHash] = useState(false);

  const [formError, setFormError] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    let active = true;
    setLoading(true);
    Promise.all([
      services.accounts.list(),
      services.categories.list(),
      isEdit && id ? services.transactions.getById(id) : Promise.resolve(null),
    ])
      .then(([accs, cats, existing]) => {
        if (!active) return;
        setAccounts(accs);
        setCategories(cats);
        const activeAccs = accs.filter((a) => a.isActive);
        const listAcc = activeAccs.length > 0 ? activeAccs : accs;
        if (existing) {
          setTxType(existing.txType);
          setAmountText(existing.amount.toLocaleString('ko-KR'));
          setTxDate(existing.txDate);
          setCategoryId(existing.categoryId ?? '');
          setAccountId(
            existing.txType === 'TRANSFER'
              ? existing.fromAccountId ?? ''
              : existing.accountId ?? ''
          );
          setToAccountId(existing.toAccountId ?? '');
          setTitle(existing.title);
          setMemo(existing.memo);
          setSourceType(existing.sourceType);
          setHasImportHash(Boolean(existing.importHash));
        } else {
          setAccountId(listAcc[0]?.id ?? '');
          setToAccountId(listAcc[1]?.id ?? listAcc[0]?.id ?? '');
          const firstExpCat = cats.find((c) => c.txType === 'EXPENSE');
          setCategoryId(firstExpCat?.id ?? '');
        }
      })
      .catch((err) => {
        if (active) setLoadError(err instanceof Error ? err.message : '정보를 불러오지 못했습니다.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [id, isEdit]);

  const filteredCats = categories.filter((c) => c.txType === (txType === 'INCOME' ? 'INCOME' : 'EXPENSE'));

  useEffect(() => {
    if (txType !== 'TRANSFER' && !filteredCats.some((c) => c.id === categoryId)) {
      setCategoryId(filteredCats[0]?.id ?? '');
    }
  }, [txType, filteredCats, categoryId]);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setFormError('');
    const amount = parseAmountInput(amountText);
    if (amount <= 0) {
      setFormError('1원 이상의 금액을 입력해 주세요.');
      return;
    }
    if (txType === 'TRANSFER' && accountId === toAccountId) {
      setFormError('출금 계좌와 입금 계좌가 같을 수 없습니다.');
      return;
    }
    setSaving(true);
    try {
      if (isEdit && id) {
        await services.transactions.update(id, {
          txType,
          amount,
          txDate,
          categoryId: txType === 'TRANSFER' ? null : categoryId || null,
          accountId: txType === 'TRANSFER' ? null : accountId || null,
          fromAccountId: txType === 'TRANSFER' ? accountId || null : null,
          toAccountId: txType === 'TRANSFER' ? toAccountId || null : null,
          title: title.trim(),
          memo: memo.trim(),
        });
        showToast('거래가 수정되었습니다.', 'success');
      } else {
        await services.transactions.create({
          txType,
          amount,
          txDate,
          categoryId: txType === 'TRANSFER' ? null : categoryId || null,
          accountId: txType === 'TRANSFER' ? null : accountId || null,
          fromAccountId: txType === 'TRANSFER' ? accountId || null : null,
          toAccountId: txType === 'TRANSFER' ? toAccountId || null : null,
          recurringRuleId: null,
          title: title.trim(),
          memo: memo.trim(),
          sourceType: 'MANUAL',
          externalTxId: null,
          importHash: null,
        });
        showToast('거래가 등록되었습니다.', 'success');
      }
      bumpDataVersion();
      navigate('/transactions');
    } catch (err) {
      setFormError(err instanceof Error ? err.message : '저장에 실패했습니다.');
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!id || !window.confirm('이 거래내역을 삭제할까요?')) return;
    await services.transactions.remove(id);
    bumpDataVersion();
    showToast('거래가 삭제되었습니다.', 'success');
    navigate('/transactions');
  };

  if (loading) return <Card><SkeletonBlock height={300} /></Card>;
  if (loadError) return <ErrorState message={loadError} onRetry={() => navigate('/transactions')} />;

  return (
    <div style={{ maxWidth: 600, margin: '0 auto' }}>
      <PageHeader
        title={isEdit ? '거래 수정' : '거래 등록'}
        description="수입·지출·계좌 이체 내역을 기록합니다."
        actions={
          isEdit ? (
            <Badge variant={hasImportHash ? 'info' : 'neutral'}>
              출처: {sourceType} {hasImportHash ? '(중복 해시 보존)' : ''}
            </Badge>
          ) : undefined
        }
      />

      <Card>
        <form className="stack-md" onSubmit={handleSubmit} noValidate>
          <div className="segmented" role="tablist" aria-label="거래 유형">
            {([
              { value: 'EXPENSE', label: '지출' },
              { value: 'INCOME', label: '수입' },
              { value: 'TRANSFER', label: '이체' },
            ] as const).map((t) => (
              <button
                key={t.value}
                type="button"
                role="tab"
                aria-selected={txType === t.value}
                className={`seg-btn ${txType === t.value ? 'active' : ''}`}
                onClick={() => setTxType(t.value)}
              >
                {t.label}
              </button>
            ))}
          </div>

          {formError && <div className="banner banner-danger" role="alert">{formError}</div>}

          <div className="field">
            <label className="field-label" htmlFor="tx-amount">금액 (원)</label>
            <input
              id="tx-amount"
              type="text"
              inputMode="numeric"
              className="input input-amount"
              placeholder="0"
              value={amountText}
              onChange={(e) => setAmountText(formatAmountInput(e.target.value))}
              required
            />
          </div>

          <div className="field">
            <label className="field-label" htmlFor="tx-date">날짜</label>
            <input
              id="tx-date"
              type="date"
              className="input"
              value={txDate}
              onChange={(e) => setTxDate(e.target.value)}
              required
            />
          </div>

          {txType !== 'TRANSFER' && (
            <>
              <div className="field">
                <label className="field-label" htmlFor="tx-category">카테고리</label>
                <select
                  id="tx-category"
                  className="select"
                  value={categoryId}
                  onChange={(e) => setCategoryId(e.target.value)}
                >
                  {filteredCats.map((c) => (
                    <option key={c.id} value={c.id}>{c.name}</option>
                  ))}
                </select>
              </div>
              <div className="field">
                <label className="field-label" htmlFor="tx-title">거래 내용</label>
                <input
                  id="tx-title"
                  className="input"
                  placeholder="예: 점심 식사, 월급"
                  value={title}
                  onChange={(e) => setTitle(e.target.value)}
                />
              </div>
            </>
          )}

          <div className="field">
            <label className="field-label" htmlFor="tx-account">
              {txType === 'INCOME' ? '입금 계좌' : '출금 계좌'}
            </label>
            <select
              id="tx-account"
              className="select"
              value={accountId}
              onChange={(e) => setAccountId(e.target.value)}
            >
              {accounts.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.name}{!a.isActive ? ' (비활성)' : ''}
                </option>
              ))}
            </select>
          </div>

          {txType === 'TRANSFER' && (
            <div className="field">
              <label className="field-label" htmlFor="tx-to-account">입금 계좌</label>
              <select
                id="tx-to-account"
                className="select"
                value={toAccountId}
                onChange={(e) => setToAccountId(e.target.value)}
              >
                {accounts.map((a) => (
                  <option key={a.id} value={a.id}>
                    {a.name}{!a.isActive ? ' (비활성)' : ''}
                  </option>
                ))}
              </select>
            </div>
          )}

          <div className="field">
            <label className="field-label" htmlFor="tx-memo">메모 (선택)</label>
            <textarea
              id="tx-memo"
              className="textarea"
              placeholder="간단한 메모"
              value={memo}
              onChange={(e) => setMemo(e.target.value)}
            />
          </div>

          <div className="row" style={{ flexWrap: 'wrap' }}>
            <Button type="submit" variant="primary" fullWidth loading={saving}>
              {isEdit ? '수정 완료' : '저장하기'}
            </Button>
            {isEdit && (
              <Button type="button" variant="danger" onClick={handleDelete}>
                삭제
              </Button>
            )}
            <Button type="button" variant="outline" onClick={() => navigate(-1)}>
              취소
            </Button>
          </div>
        </form>
      </Card>
    </div>
  );
};
