(function (global) {
  'use strict';

  function getMonthBudget(app, yearMonth) {
    return app.data.budgets.find((b) => b.yearMonth === yearMonth && b.categoryId === 'ALL');
  }

  function renderHomeBudget(app) {
    const ym = app.getYearMonth();
    const totalBudgetObj = getMonthBudget(app, ym);
    const totalBudget = totalBudgetObj ? Math.round(Number(totalBudgetObj.amount) || 0) : 0;
    const spent = app.data.transactions
      .filter((t) => t.type === 'expense' && (t.date || '').startsWith(ym))
      .reduce((s, t) => s + t.amount, 0);

    const rate = totalBudget > 0 ? Math.round((spent / totalBudget) * 100) : 0;
    const remaining = totalBudget - spent;

    const rateEl = document.getElementById('home-budget-rate');
    const barEl = document.getElementById('home-budget-bar');
    const remEl = document.getElementById('home-budget-remaining');

    rateEl.textContent = `${rate}%`;
    rateEl.classList.toggle('over', rate > 100);
    barEl.style.width = `${Math.min(rate, 100)}%`;
    barEl.classList.toggle('over', rate > 100);
    remEl.textContent = totalBudget > 0 ? app.formatKRW(remaining) : '미설정';

    const detail = document.getElementById('budget-detail-area');
    if (totalBudget <= 0) {
      detail.innerHTML = '<div class="empty-hint">이번 달 전체 예산이 설정되지 않았습니다.</div>';
    } else {
      detail.innerHTML = `
        <div class="stats-meta-row"><span>전체 예산</span><strong>${app.formatKRW(totalBudget)}</strong></div>
        <div class="stats-meta-row"><span>현재 지출 (이체 제외)</span><strong>${app.formatKRW(spent)}</strong></div>
        <div class="stats-meta-row"><span>잔여 예산</span><strong class="${remaining < 0 ? 'text-expense' : ''}">${app.formatKRW(remaining)}</strong></div>
        <div class="stats-meta-row"><span>사용률</span><strong>${rate}% ${rate > 100 ? '(초과 경고)' : ''}</strong></div>
      `;
    }
  }

  global.MMBudget = {
    getMonthBudget,
    renderHomeBudget
  };
})(window);
