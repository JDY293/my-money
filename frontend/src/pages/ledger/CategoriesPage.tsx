import React, { useCallback, useEffect, useState } from 'react';
import { Badge, Button, Card, ErrorState, PageHeader, SkeletonBlock } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { Category } from '../../types/domain';

const COLOR_PALETTE = ['#0F8A5F', '#D9383A', '#E09F3E', '#4F7CAC', '#8B5CF6', '#0EA5E9', '#14B8A6', '#EC4899', '#6F7C75'];

export const CategoriesPage: React.FC = () => {
  const { dataVersion, bumpDataVersion, showToast } = useApp();
  const [categories, setCategories] = useState<Category[]>([]);
  const [tab, setTab] = useState<'EXPENSE' | 'INCOME'>('EXPENSE');
  const [newName, setNewName] = useState('');
  const [newColor, setNewColor] = useState('#0F8A5F');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      setCategories(await services.categories.list());
    } catch (err) {
      setError(err instanceof Error ? err.message : '카테고리를 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  const handleAdd = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newName.trim()) return;
    await services.categories.create({ name: newName.trim(), txType: tab, color: newColor });
    setNewName('');
    bumpDataVersion();
    showToast('카테고리가 추가되었습니다.', 'success');
  };

  const handleDelete = async (c: Category) => {
    if (!window.confirm(`"${c.name}" 카테고리를 삭제해도 기존 거래는 미분류로 유지됩니다. 삭제할까요?`)) return;
    await services.categories.remove(c.id);
    bumpDataVersion();
    showToast('카테고리가 삭제되었습니다.');
  };

  const filtered = categories.filter((c) => c.txType === tab);

  return (
    <div style={{ maxWidth: 800, margin: '0 auto' }} className="stack-md">
      <PageHeader title="카테고리 관리" description="수입·지출 카테고리를 관리합니다." />

      <Card className="stack-md">
        <div className="tabs">
          <button type="button" className={`tab-btn ${tab === 'EXPENSE' ? 'active' : ''}`} onClick={() => setTab('EXPENSE')}>지출 카테고리</button>
          <button type="button" className={`tab-btn ${tab === 'INCOME' ? 'active' : ''}`} onClick={() => setTab('INCOME')}>수입 카테고리</button>
        </div>

        <form className="row-wrap" onSubmit={handleAdd}>
          <input
            className="input"
            style={{ flex: 1, minWidth: 180 }}
            placeholder="새 카테고리 이름"
            value={newName}
            onChange={(e) => setNewName(e.target.value)}
            required
          />
          <div className="row" style={{ gap: 6 }}>
            {COLOR_PALETTE.slice(0, 6).map((color) => (
              <button
                key={color}
                type="button"
                aria-label={`색상 ${color}`}
                onClick={() => setNewColor(color)}
                style={{
                  width: 24,
                  height: 24,
                  borderRadius: '50%',
                  background: color,
                  border: newColor === color ? '2px solid #141B17' : '2px solid transparent',
                  cursor: 'pointer',
                }}
              />
            ))}
          </div>
          <Button type="submit" variant="primary" size="sm">추가</Button>
        </form>

        {loading ? (
          <SkeletonBlock height={160} />
        ) : error ? (
          <ErrorState message={error} onRetry={load} />
        ) : (
          <div>
            {filtered.map((c) => (
              <div key={c.id} className="kv-row">
                <span className="row" style={{ gap: 10 }}>
                  <span className="dot" style={{ background: c.color, width: 12, height: 12 }} />
                  <span className="font-semibold">{c.name}</span>
                  {c.isDefault && <Badge variant="neutral">기본</Badge>}
                  <span className="text-muted tabular-nums" style={{ fontSize: 12 }}>거래 {c.transactionCount}건</span>
                </span>
                <Button variant="danger" size="sm" onClick={() => handleDelete(c)}>삭제</Button>
              </div>
            ))}
          </div>
        )}
      </Card>
    </div>
  );
};
