(function (global) {
  'use strict';

  function downloadBlob(content, filename, mimeType) {
    const blob = new Blob([content], { type: mimeType });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
  }

  async function exportJSON(app) {
    const payload = {};
    for (const store of MMDB.STORES) {
      payload[store] = await MMDB.getAll(store);
    }
    payload.exportedAt = new Date().toISOString();
    const dateStr = app.getTodayKST();
    downloadBlob(JSON.stringify(payload, null, 2), `MY-MONEY-backup-${dateStr}.json`, 'application/json');
    app.showToast('JSON 백업 파일이 다운로드되었습니다.');
  }

  async function importJSON(app, file) {
    if (!file) return;
    if (!confirm('기존 데이터를 모두 덮어쓰고 백업 파일로 복원할까요?')) return;
    try {
      const text = await file.text();
      const parsed = JSON.parse(text);
      await MMDB.clearAll();
      for (const store of MMDB.STORES) {
        if (Array.isArray(parsed[store])) {
          for (const item of parsed[store]) {
            await MMDB.put(store, item);
          }
        }
      }
      await MMDB.seedDefaultsIfNeeded();
      await app.reloadAll();
      app.showToast('백업 복원이 완료되었습니다.');
    } catch (err) {
      app.showToast('복원 실패: 올바른 JSON 백업 파일이 아닙니다.');
    }
  }

  async function exportCSV(app) {
    const catMap = Object.fromEntries(app.data.categories.map((c) => [c.id, c.name]));
    const accMap = Object.fromEntries(app.data.accounts.map((a) => [a.id, a.name]));
    const header = ['날짜', '유형', '카테고리', '거래내용', '금액', '계좌/출금계좌', '입금계좌', '메모'];
    const esc = (v) => `"${String(v ?? '').replace(/"/g, '""')}"`;

    const rows = app.data.transactions
      .slice()
      .sort((a, b) => b.date.localeCompare(a.date))
      .map((t) => [
        t.date,
        t.type === 'income' ? '수입' : t.type === 'expense' ? '지출' : '이체',
        catMap[t.categoryId] || '',
        t.title || '',
        t.amount,
        accMap[t.type === 'transfer' ? t.fromAccountId : t.accountId] || '',
        t.type === 'transfer' ? (accMap[t.toAccountId] || '') : '',
        t.memo || ''
      ].map(esc).join(','));

    const csvContent = '﻿' + [header.map(esc).join(','), ...rows].join('
');
    downloadBlob(csvContent, `MY-MONEY-transactions-${app.getTodayKST()}.csv`, 'text/csv;charset=utf-8;');
    app.showToast('CSV 파일이 다운로드되었습니다.');
  }

  global.MMBackup = {
    exportJSON,
    importJSON,
    exportCSV
  };
})(window);
