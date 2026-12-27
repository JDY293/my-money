import React, { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { CheckCircle2, Lock, Upload } from 'lucide-react';
import { Badge, Button, Card, PageHeader } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { Account, Category, ImportCandidateRow } from '../../types/domain';
import { formatKRW } from '../../utils/format';
import { parseKakaoBankXlsxLocally } from '../../utils/kakaobank';

export const ImportKakaoBankPage: React.FC = () => {
  const navigate = useNavigate();
  const { bumpDataVersion, showToast } = useApp();

  const [step, setStep] = useState<1 | 2 | 3>(1);
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [categories, setCategories] = useState<Category[]>([]);
  const [targetAccountId, setTargetAccountId] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [password, setPassword] = useState('');
  const [rows, setRows] = useState<ImportCandidateRow[]>([]);
  const [result, setResult] = useState<{ insertedCount: number; skippedDuplicateCount: number } | null>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    Promise.all([services.accounts.list(), services.categories.list()]).then(([accs, cats]) => {
      setAccounts(accs);
      setCategories(cats);
      setTargetAccountId(accs.find((a) => a.isActive)?.id ?? accs[0]?.id ?? '');
    });
  }, []);

  const handleAnalyze = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    if (!file) {
      setError('카카오뱅크 거래내역 .xlsx 파일을 선택해 주세요.');
      return;
    }
    setLoading(true);
    const pw = password;
    setPassword('');
    try {
      const parsed = await parseKakaoBankXlsxLocally(file, pw, targetAccountId, categories);
      const preview = await services.transactions.previewImport(parsed);
      setRows(preview);
      setStep(2);
    } catch (err) {
      setError(err instanceof Error ? err.message : '파일을 분석하지 못했습니다.');
    } finally {
      setLoading(false);
    }
  };

  const handleCommit = async () => {
    setLoading(true);
    try {
      const res = await services.transactions.commitImport(rows);
      setResult(res);
      bumpDataVersion();
      setStep(3);
      showToast(`${res.insertedCount}건이 등록되었습니다.`, 'success');
    } catch (err) {
      setError(err instanceof Error ? err.message : '저장 중 오류가 발생했습니다.');
    } finally {
      setLoading(false);
    }
  };

  const dupCount = rows.filter((r) => r.isDuplicate).length;
  const newCount = rows.length - dupCount;
  const selectedCount = rows.filter((r) => r.selected).length;

  return (
    <div style={{ maxWidth: 920, margin: '0 auto' }} className="stack-md">
      <PageHeader
        title="카카오뱅크 엑셀 가져오기"
        description="원본 파일과 비밀번호는 서버로 전송되지 않으며 브라우저 메모리에서만 복호화됩니다."
      />

      <div className="row" style={{ gap: 8 }}>
        <Badge variant={step >= 1 ? 'success' : 'neutral'}>1. 파일 선택</Badge>
        <Badge variant={step >= 2 ? 'success' : 'neutral'}>2. 미리보기·중복 확인</Badge>
        <Badge variant={step === 3 ? 'success' : 'neutral'}>3. 등록 완료</Badge>
      </div>

      {step === 1 && (
        <Card>
          <form className="stack-md" onSubmit={handleAnalyze}>
            <div className="banner banner-info">
              <span className="row" style={{ gap: 8 }}>
                <Lock size={16} aria-hidden="true" />
                보안 안내: 엑셀 파일과 비밀번호는 브라우저 내부에서만 처리되고 즉시 파기됩니다.
              </span>
            </div>
            {error && <div className="banner banner-danger" role="alert">{error}</div>}
            <div className="field">
              <label className="field-label" htmlFor="kb-file">엑셀 파일 (.xlsx)</label>
              <input
                id="kb-file"
                type="file"
                className="input"
                style={{ paddingTop: 10 }}
                accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,application/octet-stream"
                onChange={(e) => setFile(e.target.files?.[0] ?? null)}
              />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="kb-pw">파일 비밀번호 (없는 경우 비워두기)</label>
              <input
                id="kb-pw"
                type="password"
                className="input"
                placeholder="예: 생년월일 6자리"
                autoComplete="off"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
              />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="kb-acc">등록할 계좌</label>
              <select
                id="kb-acc"
                className="select"
                value={targetAccountId}
                onChange={(e) => setTargetAccountId(e.target.value)}
              >
                {accounts.map((a) => (
                  <option key={a.id} value={a.id}>{a.name}</option>
                ))}
              </select>
            </div>
            <Button type="submit" variant="primary" fullWidth loading={loading}>
              <Upload size={16} aria-hidden="true" />
              파일 열기 및 미리보기
            </Button>
          </form>
        </Card>
      )}

      {step === 2 && (
        <Card className="stack-md">
          <div className="row-between" style={{ flexWrap: 'wrap' }}>
            <div className="row" style={{ gap: 12, fontSize: 14 }}>
              <span>전체 <strong>{rows.length}</strong>건</span>
              <span className="text-income">신규 <strong>{newCount}</strong>건</span>
              <span className="text-muted">중복 <strong>{dupCount}</strong>건</span>
            </div>
            <div className="row">
              <Button
                variant="outline"
                size="sm"
                onClick={() => setRows((prev) => prev.map((r) => ({ ...r, selected: !r.isDuplicate })))}
              >
                신규만 선택
              </Button>
              <Button
                variant="outline"
                size="sm"
                onClick={() => setRows((prev) => prev.map((r) => ({ ...r, selected: false })))}
              >
                전체 해제
              </Button>
            </div>
          </div>

          {error && <div className="banner banner-danger" role="alert">{error}</div>}

          <div className="table-wrap">
            <table className="table">
              <thead>
                <tr>
                  <th>선택</th>
                  <th>날짜</th>
                  <th>내용</th>
                  <th>카테고리</th>
                  <th className="text-right">금액</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row, idx) => (
                  <tr key={row.tempId} style={{ opacity: row.isDuplicate ? 0.65 : 1 }}>
                    <td>
                      <input
                        type="checkbox"
                        checked={row.selected}
                        aria-label={`${row.title} 선택`}
                        onChange={(e) =>
                          setRows((prev) =>
                            prev.map((item, i) => (i === idx ? { ...item, selected: e.target.checked } : item))
                          )
                        }
                      />
                    </td>
                    <td className="tabular-nums">{row.txDate}</td>
                    <td>
                      <div className="row" style={{ gap: 6 }}>
                        <span className="font-semibold">{row.title}</span>
                        {row.isDuplicate && <Badge variant="neutral">중복</Badge>}
                      </div>
                      <div className="text-muted" style={{ fontSize: 12 }}>{row.txKind}</div>
                    </td>
                    <td>
                      <select
                        className="select input-sm"
                        style={{ minWidth: 110 }}
                        value={row.categoryId ?? ''}
                        onChange={(e) =>
                          setRows((prev) =>
                            prev.map((item, i) => (i === idx ? { ...item, categoryId: e.target.value } : item))
                          )
                        }
                      >
                        {categories
                          .filter((c) => c.txType === row.txType)
                          .map((c) => (
                            <option key={c.id} value={c.id}>{c.name}</option>
                          ))}
                      </select>
                    </td>
                    <td className={`text-right font-bold tabular-nums ${row.txType === 'INCOME' ? 'text-income' : 'text-expense'}`}>
                      {row.txType === 'INCOME' ? '+' : '-'}{formatKRW(row.amount)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="row" style={{ justifyContent: 'flex-end' }}>
            <Button variant="outline" onClick={() => setStep(1)}>이전</Button>
            <Button variant="primary" disabled={selectedCount === 0} loading={loading} onClick={handleCommit}>
              선택한 {selectedCount}건 등록하기
            </Button>
          </div>
        </Card>
      )}

      {step === 3 && result && (
        <Card>
          <div className="state-box">
            <CheckCircle2 size={40} color="var(--income)" aria-hidden="true" />
            <h2 className="state-title">거래내역 가져오기가 완료되었습니다</h2>
            <p className="state-desc">
              신규 등록 <strong>{result.insertedCount}건</strong> · 중복 제외 <strong>{result.skippedDuplicateCount}건</strong>
            </p>
            <div className="row">
              <Button variant="primary" onClick={() => navigate('/transactions')}>거래내역 보기</Button>
              <Button variant="outline" onClick={() => { setStep(1); setFile(null); setRows([]); }}>추가 가져오기</Button>
            </div>
          </div>
        </Card>
      )}
    </div>
  );
};
