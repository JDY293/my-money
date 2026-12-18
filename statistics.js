(function (global) {
  'use strict';

  function getPrevYearMonth(ym) {
    let [y, m] = ym.split('-').map(Number);
    m -= 1;
    if (m < 1) { m = 12; y -= 1; }
    return `${y}-${String(m).padStart(2, '0')}`;
  }

  function getLast6Months(ym) {
    const arr = [];
    let cur = ym;
    for (let i = 0; i < 6; i++) {
      arr.unshift(cur);
      cur = getPrevYearMonth(cur);
    }
    return arr;
  }

  function renderStats(app) {
    const ym = app.getYearMonth();
    const year = ym.slice(0, 4);
    const prevYm = getPrevYearMonth(ym);

    const monthTxs = app.data.transactions.filter((t) => (t.date || '').startsWith(ym));
    const income = monthTxs.filter((t) => t.type === 'income').reduce((s, t) => s + t.amount, 0);
    const expense = monthTxs.filter((t) => t.type === 'expense').reduce((s, t) => s + t.amount, 0);
    const net = income - expense;
    const savingRate = income > 0 ? Math.round((net / income) * 100) : 0;

    // Home hero
    document.getElementById('home-month-income').textContent = `+${app.formatKRW(income)}`;
    document.getElementById('home-month-expense').textContent = `-${app.formatKRW(expense)}`;
    document.getElementById('home-month-net').textContent = app.formatKRW(net);

    // Stats summary
    document.getElementById('stats-month-income').textContent = app.formatKRW(income);
    document.getElementById('stats-month-expense').textContent = app.formatKRW(expense);
    document.getElementById('stats-saving-rate').textContent = `${savingRate}%`;
    document.getElementById('stats-month-net').textContent = app.formatKRW(net);

    const prevExp = app.data.transactions
      .filter((t) => t.type === 'expense' && (t.date || '').startsWith(prevYm))
      .reduce((s, t) => s + t.amount, 0);
    const momDiff = expense - prevExp;
    document.getElementById('stats-mom-change').textContent =
      prevExp === 0 && expense === 0 ? '변동 없음' : `${momDiff >= 0 ? '+' : ''}${app.formatKRW(momDiff)}`;

    const yearIncome = app.data.transactions
      .filter((t) => t.type === 'income' && (t.date || '').startsWith(year))
      .reduce((s, t) => s + t.amount, 0);
    const yearExpense = app.data.transactions
      .filter((t) => t.type === 'expense' && (t.date || '').startsWith(year))
      .reduce((s, t) => s + t.amount, 0);
    document.getElementById('stats-year-income').textContent = `연간 수입: ${app.formatKRW(yearIncome)}`;
    document.getElementById('stats-year-expense').textContent = `연간 지출: ${app.formatKRW(yearExpense)}`;

    // Category Donut
    renderDonut(app, monthTxs.filter((t) => t.type === 'expense'), expense);

    // Bar & Line (last 6 months)
    const months = getLast6Months(ym);
    const monthlyData = months.map((m) => {
      const txs = app.data.transactions.filter((t) => (t.date || '').startsWith(m));
      return {
        label: m.slice(5) + '월',
        income: txs.filter((t) => t.type === 'income').reduce((s, t) => s + t.amount, 0),
        expense: txs.filter((t) => t.type === 'expense').reduce((s, t) => s + t.amount, 0)
      };
    });
    renderBarChart(monthlyData);
    renderLineChart(monthlyData);
  }

  function renderDonut(app, expenseTxs, totalExpense) {
    const wrap = document.getElementById('chart-donut-wrap');
    const listEl = document.getElementById('stats-category-list');

    if (totalExpense <= 0) {
      wrap.innerHTML = '<div class="empty-state">지출 데이터가 없습니다.</div>';
      listEl.innerHTML = '';
      return;
    }

    const catMap = Object.fromEntries(app.data.categories.map((c) => [c.id, c]));
    const totals = {};
    expenseTxs.forEach((t) => {
      totals[t.categoryId] = (totals[t.categoryId] || 0) + t.amount;
    });

    const sorted = Object.entries(totals)
      .map(([id, amt]) => ({
        name: (catMap[id] && catMap[id].name) || '미분류',
        color: (catMap[id] && catMap[id].color) || '#6B7684',
        amount: amt,
        pct: Math.round((amt / totalExpense) * 100)
      }))
      .sort((a, b) => b.amount - a.amount);

    const r = 64;
    const c = 2 * Math.PI * r;
    let offset = 0;
    const circles = sorted.map((item) => {
      const frac = item.amount / totalExpense;
      const dash = frac * c;
      const seg = `<circle r="${r}" cx="90" cy="90" fill="transparent" stroke="${item.color}" stroke-width="26" stroke-dasharray="${dash} ${c}" stroke-dashoffset="${-offset}" transform="rotate(-90 90 90)" />`;
      offset += dash;
      return seg;
    }).join('');

    wrap.innerHTML = `<svg width="180" height="180" viewBox="0 0 180 180">${circles}<text x="90" y="95" text-anchor="middle" font-size="13" font-weight="700" fill="#191F28">${app.formatKRW(totalExpense)}</text></svg>`;
    listEl.innerHTML = sorted.map((item) => `
      <div class="breakdown-row">
        <span><span class="dot" style="background:${item.color}"></span>${app.escapeHtml(item.name)} (${item.pct}%)</span>
        <strong>${app.formatKRW(item.amount)}</strong>
      </div>
    `).join('');
  }

  function renderBarChart(data) {
    const wrap = document.getElementById('chart-bar-wrap');
    const maxVal = Math.max(1, ...data.map((d) => Math.max(d.income, d.expense)));
    const w = 320, h = 140, padB = 24, usableH = h - padB - 14;
    const colW = w / data.length;

    const bars = data.map((d, i) => {
      const x = i * colW + 10;
      const incH = Math.round((d.income / maxVal) * usableH);
      const expH = Math.round((d.expense / maxVal) * usableH);
      return `
        <rect x="${x}" y="${h - padB - incH}" width="12" height="${incH}" rx="3" fill="#0F9D58"/>
        <rect x="${x + 15}" y="${h - padB - expH}" width="12" height="${expH}" rx="3" fill="#E53935"/>
        <text x="${x + 14}" y="${h - 6}" text-anchor="middle" font-size="10" fill="#6B7684">${d.label}</text>
      `;
    }).join('');

    wrap.innerHTML = `<svg width="${w}" height="${h}" viewBox="0 0 ${w} ${h}">${bars}</svg>`;
  }

  function renderLineChart(data) {
    const wrap = document.getElementById('chart-line-wrap');
    const maxVal = Math.max(1, ...data.map((d) => d.expense));
    const w = 320, h = 130, padB = 24, padX = 24;
    const usableH = h - padB - 16;
    const step = (w - padX * 2) / Math.max(1, data.length - 1);

    const pts = data.map((d, i) => {
      const x = padX + i * step;
      const y = h - padB - Math.round((d.expense / maxVal) * usableH);
      return { x, y, label: d.label };
    });

    const poly = pts.map((p) => `${p.x},${p.y}`).join(' ');
    const dots = pts.map((p) => `
      <circle cx="${p.x}" cy="${p.y}" r="4" fill="#3182F6"/>
      <text x="${p.x}" y="${h - 6}" text-anchor="middle" font-size="10" fill="#6B7684">${p.label}</text>
    `).join('');

    wrap.innerHTML = `<svg width="${w}" height="${h}" viewBox="0 0 ${w} ${h}">
      <polyline fill="none" stroke="#3182F6" stroke-width="2.5" points="${poly}"/>
      ${dots}
    </svg>`;
  }

  global.MMStats = { renderStats };
})(window);
