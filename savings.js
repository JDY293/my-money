(function (global) {
  'use strict';

  function renderSavings(app) {
    const goals = app.data.savingsGoals;
    const homeRateEl = document.getElementById('home-savings-rate');
    const homeBarEl = document.getElementById('home-savings-bar');
    const homeSumEl = document.getElementById('home-savings-summary');
    const listEl = document.getElementById('savings-list');

    if (goals.length === 0) {
      homeRateEl.textContent = '0%';
      homeBarEl.style.width = '0%';
      homeSumEl.textContent = '등록된 저축 목표가 없습니다.';
      listEl.innerHTML = '<div class="empty-state">등록된 저축 목표가 없습니다.</div>';
      return;
    }

    const totalTarget = goals.reduce((s, g) => s + Math.round(Number(g.targetAmount) || 0), 0);
    const totalCurrent = goals.reduce((s, g) => s + Math.round(Number(g.currentAmount) || 0), 0);
    const overallRate = totalTarget > 0 ? Math.round((totalCurrent / totalTarget) * 100) : 0;

    homeRateEl.textContent = `${overallRate}%`;
    homeBarEl.style.width = `${Math.min(overallRate, 100)}%`;
    homeSumEl.textContent = `목표 ${app.formatKRW(totalTarget)} 중 ${app.formatKRW(totalCurrent)} 달성`;

    listEl.innerHTML = goals.map((g) => {
      const rate = g.targetAmount > 0 ? Math.round((g.currentAmount / g.targetAmount) * 100) : 0;
      return `
        <div class="list-row">
          <div class="list-row-top">
            <strong>${app.escapeHtml(g.name)} ${rate >= 100 ? '🎉' : ''}</strong>
            <span class="text-primary font-bold">${rate}%</span>
          </div>
          <div class="progress-track" style="margin-top:6px;">
            <div class="progress-fill savings" style="width:${Math.min(rate, 100)}%"></div>
          </div>
          <div class="budget-meta">
            <span>${app.formatKRW(g.currentAmount)} / ${app.formatKRW(g.targetAmount)}</span>
            <span>${g.targetDate || ''}</span>
          </div>
          <div class="tx-actions">
            <button type="button" class="btn-secondary btn-sm" onclick="MM.openSavingsModal('${g.id}')">금액/목표 수정</button>
            <button type="button" class="btn-danger btn-sm" onclick="MM.deleteSavings('${g.id}')">삭제</button>
          </div>
        </div>
      `;
    }).join('');
  }

  global.MMSavings = { renderSavings };
})(window);
