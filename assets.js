(function (global) {
  'use strict';

  function computeAccountBalances(accounts, transactions) {
    const map = {};
    accounts.forEach((acc) => {
      map[acc.id] = Math.round(Number(acc.initialBalance) || 0);
    });

    transactions.forEach((tx) => {
      const amt = Math.round(Number(tx.amount) || 0);
      if (tx.type === 'income') {
        if (map[tx.accountId] !== undefined) map[tx.accountId] += amt;
      } else if (tx.type === 'expense') {
        if (map[tx.accountId] !== undefined) map[tx.accountId] -= amt;
      } else if (tx.type === 'transfer') {
        if (map[tx.fromAccountId] !== undefined) map[tx.fromAccountId] -= amt;
        if (map[tx.toAccountId] !== undefined) map[tx.toAccountId] += amt;
      }
    });

    return map;
  }

  function computeTotalAssets(accounts, balances) {
    return accounts
      .filter((a) => a.isActive !== false)
      .reduce((sum, a) => sum + (balances[a.id] || 0), 0);
  }

  function renderAccounts(app) {
    const listEl = document.getElementById('accounts-list');
    const totalEl = document.getElementById('assets-total-amount');
    const balances = computeAccountBalances(app.data.accounts, app.data.transactions);
    const total = computeTotalAssets(app.data.accounts, balances);

    totalEl.textContent = app.formatKRW(total);
    document.getElementById('home-total-assets').textContent = app.formatKRW(total);

    if (app.data.accounts.length === 0) {
      listEl.innerHTML = '<div class="empty-state">등록된 계좌가 없습니다.</div>';
      return;
    }

    listEl.innerHTML = app.data.accounts.map((acc) => {
      const bal = balances[acc.id] || 0;
      const status = acc.isActive === false ? ' (비활성)' : '';
      return `
        <div class="list-row">
          <div class="list-row-top">
            <div>
              <strong>${app.escapeHtml(acc.name)}${status}</strong>
              <div class="tx-sub">${app.escapeHtml(acc.type)} · 초기 ${app.formatKRW(acc.initialBalance)}</div>
            </div>
            <div class="font-bold">${app.formatKRW(bal)}</div>
          </div>
          <div class="tx-actions">
            <button type="button" class="btn-secondary btn-sm" onclick="MM.openAccountModal('${acc.id}')">수정</button>
            <button type="button" class="btn-secondary btn-sm" onclick="MM.toggleAccountActive('${acc.id}')">${acc.isActive === false ? '활성화' : '비활성화'}</button>
          </div>
        </div>
      `;
    }).join('');
  }

  global.MMAssets = {
    computeAccountBalances,
    computeTotalAssets,
    renderAccounts
  };
})(window);
