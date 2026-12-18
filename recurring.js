(function (global) {
  'use strict';

  function advanceDate(dateStr, freq) {
    const [y, m, d] = dateStr.split('-').map(Number);
    const dt = new Date(y, m - 1, d);
    if (freq === 'daily') dt.setDate(dt.getDate() + 1);
    else if (freq === 'weekly') dt.setDate(dt.getDate() + 7);
    else if (freq === 'monthly') dt.setMonth(dt.getMonth() + 1);
    else if (freq === 'yearly') dt.setFullYear(dt.getFullYear() + 1);
    return `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}`;
  }

  function getDueItems(app) {
    const today = app.getTodayKST();
    const existingKeys = new Set(app.data.recurringOccurrences.map((o) => `${o.recurringId}_${o.scheduledDate}`));
    const due = [];

    app.data.recurring.filter((r) => r.isActive).forEach((r) => {
      let cur = r.nextDate || r.startDate;
      let guard = 0;
      while (cur && cur <= today && (!r.endDate || cur <= r.endDate) && guard < 12) {
        const key = `${r.id}_${cur}`;
        if (!existingKeys.has(key)) {
          due.push({ recurring: r, scheduledDate: cur });
        }
        cur = advanceDate(cur, r.frequency);
        guard++;
      }
    });
    return due;
  }

  function renderRecurring(app) {
    const dueEl = document.getElementById('recurring-due-area');
    const listEl = document.getElementById('recurring-list');
    const due = getDueItems(app);

    if (due.length > 0) {
      dueEl.innerHTML = due.slice(0, 5).map((item) => `
        <div class="due-banner">
          <div><strong>예정 거래:</strong> ${app.escapeHtml(item.recurring.title)} (${item.scheduledDate}) · ${app.formatKRW(item.recurring.amount)}</div>
          <div class="tx-actions">
            <button type="button" class="btn-primary btn-sm" onclick="MM.confirmRecurringOccurrence('${item.recurring.id}','${item.scheduledDate}')">실제 거래로 반영</button>
          </div>
        </div>
      `).join('');
    } else {
      dueEl.innerHTML = '';
    }

    if (app.data.recurring.length === 0) {
      listEl.innerHTML = '<div class="empty-state">등록된 반복 거래 규칙이 없습니다.</div>';
      return;
    }

    const freqLabel = { daily: '매일', weekly: '매주', monthly: '매월', yearly: '매년' };
    listEl.innerHTML = app.data.recurring.map((r) => `
      <div class="list-row">
        <div class="list-row-top">
          <div>
            <strong>${app.escapeHtml(r.title)} ${r.isActive ? '' : '(중지됨)'}</strong>
            <div class="tx-sub">${freqLabel[r.frequency] || r.frequency} · 다음 예정: ${r.nextDate}</div>
          </div>
          <strong class="${r.type === 'income' ? 'text-income' : 'text-expense'}">${app.formatKRW(r.amount)}</strong>
        </div>
        <div class="tx-actions">
          <button type="button" class="btn-secondary btn-sm" onclick="MM.toggleRecurring('${r.id}')">${r.isActive ? '중지' : '재개'}</button>
          <button type="button" class="btn-danger btn-sm" onclick="MM.deleteRecurring('${r.id}')">삭제</button>
        </div>
      </div>
    `).join('');
  }

  global.MMRecurring = {
    advanceDate,
    getDueItems,
    renderRecurring
  };
})(window);
