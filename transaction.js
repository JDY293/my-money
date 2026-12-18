(function (global) {
  'use strict';

  function renderRecentHome(app) {
    const container = document.getElementById('home-recent-list');
    const ym = app.getYearMonth();
    const monthTxs = app.data.transactions
      .filter((t) => (t.date || '').startsWith(ym))
      .sort((a, b) => (b.date + b.createdAt).localeCompare(a.date + a.createdAt))
      .slice(0, 5);

    if (monthTxs.length === 0) {
      container.innerHTML = `
        <div class="empty-state">
          <p>${ym}에 등록된 거래가 없습니다.</p>
          <button type="button" class="btn-secondary btn-sm" onclick="MM.switchTab('add')">첫 거래 등록하기</button>
        </div>`;
      return;
    }

    container.innerHTML = monthTxs.map((tx) => renderTxRow(app, tx)).join('');
  }

  function renderTxRow(app, tx) {
    const catMap = Object.fromEntries(app.data.categories.map((c) => [c.id, c]));
    const accMap = Object.fromEntries(app.data.accounts.map((a) => [a.id, a]));
    let title = tx.title || '';
    let sub = '';
    let amtClass = '';
    let prefix = '';

    if (tx.type === 'transfer') {
      const fromName = (accMap[tx.fromAccountId] && accMap[tx.fromAccountId].name) || '삭제된 계좌';
      const toName = (accMap[tx.toAccountId] && accMap[tx.toAccountId].name) || '삭제된 계좌';
      title = title || `이체 (${fromName} → ${toName})`;
      sub = `${tx.date} · 이체`;
      amtClass = 'text-muted';
      prefix = '';
    } else {
      const catName = (catMap[tx.categoryId] && catMap[tx.categoryId].name) || '미분류';
      const accName = (accMap[tx.accountId] && accMap[tx.accountId].name) || '계좌 없음';
      title = title || catName;
      sub = `${catName} · ${accName}${tx.memo ? ' · ' + app.escapeHtml(tx.memo) : ''}`;
      if (tx.type === 'income') {
        amtClass = 'text-income';
        prefix = '+';
      } else {
        amtClass = 'text-expense';
        prefix = '-';
      }
    }

    return `
      <div class="tx-item" onclick="MM.openTxDetail('${tx.id}')">
        <div class="tx-main">
          <div class="tx-title">${app.escapeHtml(title)}</div>
          <div class="tx-sub">${sub}</div>
        </div>
        <div class="tx-right">
          <div class="tx-amount ${amtClass}">${prefix}${app.formatKRW(tx.amount)}</div>
        </div>
      </div>
    `;
  }

  function renderHistory(app) {
    const container = document.getElementById('history-list');
    const search = (document.getElementById('history-search').value || '').trim().toLowerCase();
    const catFilter = document.getElementById('history-category-filter').value;
    const accFilter = document.getElementById('history-account-filter').value;
    const dateFrom = document.getElementById('history-date-from').value;
    const dateTo = document.getElementById('history-date-to').value;
    const typeFilter = app.state.historyTypeFilter || 'all';
    const ym = app.getYearMonth();

    let list = app.data.transactions.filter((tx) => {
      if (!dateFrom && !dateTo && !(tx.date || '').startsWith(ym)) return false;
      if (dateFrom && tx.date < dateFrom) return false;
      if (dateTo && tx.date > dateTo) return false;
      if (typeFilter !== 'all' && tx.type !== typeFilter) return false;
      if (catFilter !== 'all' && tx.categoryId !== catFilter) return false;
      if (accFilter !== 'all') {
        const matchAcc = tx.accountId === accFilter || tx.fromAccountId === accFilter || tx.toAccountId === accFilter;
        if (!matchAcc) return false;
      }
      if (search) {
        const text = `${tx.title || ''} ${tx.memo || ''}`.toLowerCase();
        if (!text.includes(search)) return false;
      }
      return true;
    });

    list.sort((a, b) => (b.date + b.createdAt).localeCompare(a.date + a.createdAt));

    if (list.length === 0) {
      container.innerHTML = '<div class="empty-state"><p>조건에 맞는 거래 내역이 없습니다.</p></div>';
      return;
    }

    const groups = {};
    list.forEach((tx) => {
      if (!groups[tx.date]) groups[tx.date] = [];
      groups[tx.date].push(tx);
    });

    container.innerHTML = Object.keys(groups)
      .sort((a, b) => b.localeCompare(a))
      .map((date) => {
        const items = groups[date];
        const dayExp = items.filter((t) => t.type === 'expense').reduce((s, t) => s + t.amount, 0);
        const dayInc = items.filter((t) => t.type === 'income').reduce((s, t) => s + t.amount, 0);
        return `
          <div class="date-group-header">
            <span>${date}</span>
            <span>${dayInc > 0 ? '+' + app.formatKRW(dayInc) + ' ' : ''}${dayExp > 0 ? '-' + app.formatKRW(dayExp) : ''}</span>
          </div>
          ${items.map((tx) => renderTxRow(app, tx)).join('')}
        `;
      }).join('');
  }

  function populateHistoryFilters(app) {
    const catSel = document.getElementById('history-category-filter');
    const accSel = document.getElementById('history-account-filter');
    const prevCat = catSel.value;
    const prevAcc = accSel.value;

    catSel.innerHTML = '<option value="all">전체 카테고리</option>' +
      app.data.categories.map((c) => `<option value="${c.id}">${app.escapeHtml(c.name)} (${c.type === 'income' ? '수입' : '지출'})</option>`).join('');
    accSel.innerHTML = '<option value="all">전체 계좌</option>' +
      app.data.accounts.map((a) => `<option value="${a.id}">${app.escapeHtml(a.name)}</option>`).join('');

    if ([...catSel.options].some((o) => o.value === prevCat)) catSel.value = prevCat;
    if ([...accSel.options].some((o) => o.value === prevAcc)) accSel.value = prevAcc;
  }

  global.MMTx = {
    renderRecentHome,
    renderHistory,
    populateHistoryFilters
  };
})(window);
