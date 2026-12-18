(function (global) {
  'use strict';

  function getTodayKST() {
    const now = new Date();
    const kst = new Date(now.getTime() + (now.getTimezoneOffset() * 60000) + (9 * 3600000));
    return `${kst.getFullYear()}-${String(kst.getMonth() + 1).padStart(2, '0')}-${String(kst.getDate()).padStart(2, '0')}`;
  }

  function formatKRW(value) {
    return `${Math.round(Number(value) || 0).toLocaleString('ko-KR')}원`;
  }

  function escapeHtml(str) {
    return String(str ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  const today = getTodayKST();
  const app = {
    state: {
      currentTab: 'home',
      currentYear: Number(today.slice(0, 4)),
      currentMonth: Number(today.slice(5, 7)),
      txType: 'expense',
      historyTypeFilter: 'all',
      isSubmitting: false
    },
    data: {
      transactions: [],
      categories: [],
      accounts: [],
      budgets: [],
      recurring: [],
      recurringOccurrences: [],
      savingsGoals: []
    },
    getTodayKST,
    formatKRW,
    escapeHtml,
    getYearMonth() {
      return `${app.state.currentYear}-${String(app.state.currentMonth).padStart(2, '0')}`;
    },
    showToast(msg) {
      const el = document.getElementById('toast');
      el.textContent = msg;
      el.classList.remove('hidden');
      clearTimeout(app._toastTimer);
      app._toastTimer = setTimeout(() => el.classList.add('hidden'), 2400);
    },
    switchTab(tab) {
      app.state.currentTab = tab;
      document.querySelectorAll('.view').forEach((v) => v.classList.remove('active'));
      const target = document.getElementById(`view-${tab}`);
      if (target) target.classList.add('active');
      document.querySelectorAll('.nav-item').forEach((b) => b.classList.toggle('active', b.dataset.nav === tab));
      const titles = { home: 'MY MONEY', history: '거래 내역', add: '거래 등록', stats: '통계 및 분석', assets: '자산 관리' };
      document.getElementById('header-title').textContent = titles[tab] || 'MY MONEY';
      if (tab === 'add' && !document.getElementById('tx-edit-id').value) {
        app.renderTxFormOptions();
      }
      window.scrollTo({ top: 0, behavior: 'instant' });
    },
    updateMonthLabel() {
      document.getElementById('current-month-label').textContent = `${app.state.currentYear}년 ${app.state.currentMonth}월`;
    },
    renderAll() {
      app.updateMonthLabel();
      MMAssets.renderAccounts(app);
      MMTx.populateHistoryFilters(app);
      MMTx.renderRecentHome(app);
      MMTx.renderHistory(app);
      MMBudget.renderHomeBudget(app);
      MMStats.renderStats(app);
      MMSavings.renderSavings(app);
      MMRecurring.renderRecurring(app);
      app.renderTxFormOptions();
    },
    async reloadAll() {
      const [transactions, categories, accounts, budgets, recurring, recurringOccurrences, savingsGoals] = await Promise.all([
        MMDB.getAll('transactions'),
        MMDB.getAll('categories'),
        MMDB.getAll('accounts'),
        MMDB.getAll('budgets'),
        MMDB.getAll('recurring'),
        MMDB.getAll('recurringOccurrences'),
        MMDB.getAll('savingsGoals')
      ]);
      app.data = { transactions, categories, accounts, budgets, recurring, recurringOccurrences, savingsGoals };
      app.renderAll();
    },
    renderTxFormOptions(selectedCat, selectedAcc, selectedToAcc) {
      const catSel = document.getElementById('tx-category');
      const accSel = document.getElementById('tx-account');
      const toSel = document.getElementById('tx-to-account');

      if (app.state.txType === 'transfer') {
        document.getElementById('group-category').classList.add('hidden');
        document.getElementById('group-title').classList.add('hidden');
        document.getElementById('group-to-account').classList.remove('hidden');
        document.getElementById('label-account').textContent = '출금 계좌';
      } else {
        document.getElementById('group-category').classList.remove('hidden');
        document.getElementById('group-title').classList.remove('hidden');
        document.getElementById('group-to-account').classList.add('hidden');
        document.getElementById('label-account').textContent = app.state.txType === 'income' ? '입금 계좌' : '출금 계좌';

        const cats = app.data.categories.filter((c) => c.type === app.state.txType);
        catSel.innerHTML = cats.map((c) => `<option value="${c.id}">${escapeHtml(c.name)}</option>`).join('');
        if (selectedCat) catSel.value = selectedCat;
      }

      const activeAccs = app.data.accounts.filter((a) => a.isActive !== false);
      const listForSelect = activeAccs.length > 0 ? activeAccs : app.data.accounts;
      const accHtml = listForSelect.map((a) => `<option value="${a.id}">${escapeHtml(a.name)}</option>`).join('');
      accSel.innerHTML = accHtml;
      toSel.innerHTML = accHtml;
      if (selectedAcc) accSel.value = selectedAcc;
      if (selectedToAcc) toSel.value = selectedToAcc;
      else if (listForSelect.length > 1 && app.state.txType === 'transfer') toSel.selectedIndex = 1;
    },
    openModal(title, html) {
      document.getElementById('dynamic-modal-title').textContent = title;
      document.getElementById('dynamic-modal-body').innerHTML = html;
      document.getElementById('dynamic-modal').classList.remove('hidden');
    },
    closeModal(id) {
      document.getElementById(id).classList.add('hidden');
    },
    openTxDetail(id) {
      const tx = app.data.transactions.find((t) => t.id === id);
      if (!tx) return;
      app.openModal('거래 상세', `
        <div class="settings-item"><span>날짜</span><strong>${tx.date}</strong></div>
        <div class="settings-item"><span>유형</span><strong>${tx.type === 'income' ? '수입' : tx.type === 'expense' ? '지출' : '이체'}</strong></div>
        <div class="settings-item"><span>금액</span><strong>${formatKRW(tx.amount)}</strong></div>
        <div class="settings-item"><span>내용</span><strong>${escapeHtml(tx.title || '-')}</strong></div>
        <div class="settings-item"><span>메모</span><strong>${escapeHtml(tx.memo || '-')}</strong></div>
        <div class="settings-actions">
          <button type="button" class="btn-primary full-width" onclick="MM.startEditTx('${tx.id}')">수정하기</button>
          <button type="button" class="btn-danger full-width" onclick="MM.deleteTx('${tx.id}')">삭제하기</button>
        </div>
      `);
    },
    startEditTx(id) {
      const tx = app.data.transactions.find((t) => t.id === id);
      if (!tx) return;
      app.closeModal('dynamic-modal');
      app.state.txType = tx.type;
      document.querySelectorAll('.seg-btn').forEach((b) => b.classList.toggle('active', b.dataset.txType === tx.type));
      document.getElementById('tx-edit-id').value = tx.id;
      document.getElementById('tx-form-heading').textContent = '거래 수정';
      document.getElementById('btn-cancel-edit').classList.remove('hidden');
      document.getElementById('btn-tx-submit').textContent = '수정 완료';
      document.getElementById('tx-amount').value = Number(tx.amount).toLocaleString('ko-KR');
      document.getElementById('tx-date').value = tx.date;
      document.getElementById('tx-title').value = tx.title || '';
      document.getElementById('tx-memo').value = tx.memo || '';
      app.renderTxFormOptions(tx.categoryId, tx.type === 'transfer' ? tx.fromAccountId : tx.accountId, tx.toAccountId);
      app.switchTab('add');
    },
    cancelEditTx() {
      document.getElementById('tx-edit-id').value = '';
      document.getElementById('tx-form-heading').textContent = '거래 등록';
      document.getElementById('btn-cancel-edit').classList.add('hidden');
      document.getElementById('btn-tx-submit').textContent = '저장하기';
      document.getElementById('tx-form').reset();
      document.getElementById('tx-date').value = getTodayKST();
      app.renderTxFormOptions();
    },
    async deleteTx(id) {
      if (!confirm('이 거래 내역을 삭제할까요? 계좌 잔액과 통계가 즉시 재계산됩니다.')) return;
      await MMDB.remove('transactions', id);
      app.closeModal('dynamic-modal');
      await app.reloadAll();
      app.showToast('거래가 삭제되었습니다.');
    },
    openBudgetModal() {
      const ym = app.getYearMonth();
      const existing = MMBudget.getMonthBudget(app, ym);
      app.openModal(`${ym} 전체 예산 설정`, `
        <form id="budget-form">
          <div class="form-group">
            <label>월간 예산 (원)</label>
            <input type="number" id="modal-budget-amount" class="input-field amount-input" min="0" step="1" value="${existing ? existing.amount : 1500000}" required>
          </div>
          <button type="submit" class="btn-primary full-width">저장</button>
        </form>
      `);
      document.getElementById('budget-form').onsubmit = async (e) => {
        e.preventDefault();
        const amount = Math.round(Number(document.getElementById('modal-budget-amount').value) || 0);
        await MMDB.put('budgets', { id: `budget_${ym}_ALL`, yearMonth: ym, categoryId: 'ALL', amount });
        app.closeModal('dynamic-modal');
        await app.reloadAll();
        app.showToast('월간 예산이 저장되었습니다.');
      };
    },
    openAccountModal(editId) {
      const acc = editId ? app.data.accounts.find((a) => a.id === editId) : null;
      app.openModal(acc ? '계좌 수정' : '계좌 추가', `
        <form id="account-form">
          <div class="form-group">
            <label>계좌명</label>
            <input type="text" id="acc-name" class="input-field" value="${acc ? escapeHtml(acc.name) : ''}" required>
          </div>
          <div class="form-group">
            <label>유형</label>
            <select id="acc-type" class="input-field">
              ${['현금', '입출금 통장', '저축·예금', '기타 자산'].map((t) => `<option value="${t}" ${acc && acc.type === t ? 'selected' : ''}>${t}</option>`).join('')}
            </select>
          </div>
          <div class="form-group">
            <label>초기 잔액 (원)</label>
            <input type="number" id="acc-init" class="input-field" value="${acc ? acc.initialBalance : 0}" step="1" required>
          </div>
          <button type="submit" class="btn-primary full-width">저장</button>
        </form>
      `);
      document.getElementById('account-form').onsubmit = async (e) => {
        e.preventDefault();
        await MMDB.put('accounts', {
          id: acc ? acc.id : MMDB.makeId('acc'),
          name: document.getElementById('acc-name').value.trim(),
          type: document.getElementById('acc-type').value,
          initialBalance: Math.round(Number(document.getElementById('acc-init').value) || 0),
          isActive: acc ? acc.isActive !== false : true,
          createdAt: acc ? acc.createdAt : new Date().toISOString()
        });
        app.closeModal('dynamic-modal');
        await app.reloadAll();
        app.showToast('계좌 정보가 저장되었습니다.');
      };
    },
    async toggleAccountActive(id) {
      const acc = app.data.accounts.find((a) => a.id === id);
      if (!acc) return;
      acc.isActive = acc.isActive === false;
      await MMDB.put('accounts', acc);
      await app.reloadAll();
    },
    openSavingsModal(editId) {
      const g = editId ? app.data.savingsGoals.find((x) => x.id === editId) : null;
      app.openModal(g ? '저축 목표 수정' : '저축 목표 추가', `
        <form id="savings-form">
          <div class="form-group"><label>목표 이름</label><input type="text" id="sav-name" class="input-field" value="${g ? escapeHtml(g.name) : ''}" required></div>
          <div class="form-group"><label>목표 금액 (원)</label><input type="number" id="sav-target" class="input-field" min="1" value="${g ? g.targetAmount : ''}" required></div>
          <div class="form-group"><label>현재 저축 금액 (원)</label><input type="number" id="sav-current" class="input-field" min="0" value="${g ? g.currentAmount : 0}" required></div>
          <div class="form-group"><label>달성 예정일</label><input type="date" id="sav-date" class="input-field" value="${g ? (g.targetDate || '') : ''}"></div>
          <button type="submit" class="btn-primary full-width">저장</button>
        </form>
      `);
      document.getElementById('savings-form').onsubmit = async (e) => {
        e.preventDefault();
        const targetAmount = Math.round(Number(document.getElementById('sav-target').value) || 0);
        const currentAmount = Math.round(Number(document.getElementById('sav-current').value) || 0);
        await MMDB.put('savingsGoals', {
          id: g ? g.id : MMDB.makeId('sav'),
          name: document.getElementById('sav-name').value.trim(),
          targetAmount,
          currentAmount,
          targetDate: document.getElementById('sav-date').value,
          isCompleted: currentAmount >= targetAmount
        });
        app.closeModal('dynamic-modal');
        await app.reloadAll();
        app.showToast('저축 목표가 저장되었습니다.');
      };
    },
    async deleteSavings(id) {
      if (!confirm('이 저축 목표를 삭제할까요?')) return;
      await MMDB.remove('savingsGoals', id);
      await app.reloadAll();
    },
    openRecurringModal() {
      const catOpts = app.data.categories.map((c) => `<option value="${c.id}">${escapeHtml(c.name)} (${c.type === 'income' ? '수입' : '지출'})</option>`).join('');
      const accOpts = app.data.accounts.map((a) => `<option value="${a.id}">${escapeHtml(a.name)}</option>`).join('');
      app.openModal('반복 거래 규칙 추가', `
        <form id="rec-form">
          <div class="form-group"><label>유형</label><select id="rec-type" class="input-field"><option value="expense">지출</option><option value="income">수입</option></select></div>
          <div class="form-group"><label>제목</label><input type="text" id="rec-title" class="input-field" placeholder="예: 월세, 넷플릭스" required></div>
          <div class="form-group"><label>금액 (원)</label><input type="number" id="rec-amount" class="input-field" min="1" required></div>
          <div class="form-group"><label>카테고리</label><select id="rec-cat" class="input-field">${catOpts}</select></div>
          <div class="form-group"><label>계좌</label><select id="rec-acc" class="input-field">${accOpts}</select></div>
          <div class="form-group"><label>반복 주기</label><select id="rec-freq" class="input-field"><option value="monthly">매월</option><option value="weekly">매주</option><option value="daily">매일</option><option value="yearly">매년</option></select></div>
          <div class="form-group"><label>시작일</label><input type="date" id="rec-start" class="input-field" value="${getTodayKST()}" required></div>
          <button type="submit" class="btn-primary full-width">규칙 저장</button>
        </form>
      `);
      document.getElementById('rec-form').onsubmit = async (e) => {
        e.preventDefault();
        const startDate = document.getElementById('rec-start').value;
        await MMDB.put('recurring', {
          id: MMDB.makeId('rec'),
          type: document.getElementById('rec-type').value,
          title: document.getElementById('rec-title').value.trim(),
          amount: Math.round(Number(document.getElementById('rec-amount').value) || 0),
          categoryId: document.getElementById('rec-cat').value,
          accountId: document.getElementById('rec-acc').value,
          frequency: document.getElementById('rec-freq').value,
          startDate,
          endDate: '',
          nextDate: startDate,
          isActive: true
        });
        app.closeModal('dynamic-modal');
        await app.reloadAll();
        app.showToast('반복 거래 규칙이 추가되었습니다.');
      };
    },
    async confirmRecurringOccurrence(recId, scheduledDate) {
      const rec = app.data.recurring.find((r) => r.id === recId);
      if (!rec) return;
      const occId = `occ_${recId}_${scheduledDate}`;
      const already = app.data.recurringOccurrences.some((o) => o.id === occId);
      if (already) return;
      const txId = MMDB.makeId('tx');
      await MMDB.put('transactions', {
        id: txId,
        type: rec.type,
        amount: Math.round(rec.amount),
        date: scheduledDate,
        categoryId: rec.categoryId,
        accountId: rec.accountId,
        title: rec.title,
        memo: '반복 거래 자동 반영',
        recurringId: rec.id,
        createdAt: new Date().toISOString(),
        updatedAt: new Date().toISOString()
      });
      await MMDB.put('recurringOccurrences', {
        id: occId,
        recurringId: rec.id,
        scheduledDate,
        transactionId: txId,
        status: 'confirmed'
      });
      rec.nextDate = MMRecurring.advanceDate(scheduledDate, rec.frequency);
      await MMDB.put('recurring', rec);
      await app.reloadAll();
      app.showToast('예정 거래가 실제 거래로 반영되었습니다.');
    },
    async toggleRecurring(id) {
      const r = app.data.recurring.find((x) => x.id === id);
      if (!r) return;
      r.isActive = !r.isActive;
      await MMDB.put('recurring', r);
      await app.reloadAll();
    },
    async deleteRecurring(id) {
      if (!confirm('이 반복 거래 규칙을 삭제할까요?')) return;
      await MMDB.remove('recurring', id);
      await app.reloadAll();
    },
    openCategoryModal() {
      app.closeModal('settings-modal');
      const rows = app.data.categories.map((c) => `
        <div class="settings-item">
          <span><span class="dot" style="background:${c.color}"></span>${escapeHtml(c.name)} (${c.type === 'income' ? '수입' : '지출'})</span>
          <button type="button" class="text-btn text-expense" onclick="MM.deleteCategory('${c.id}')">삭제</button>
        </div>
      `).join('');
      app.openModal('카테고리 관리', `
        <form id="cat-add-form" style="margin-bottom:14px;">
          <div class="filter-row">
            <select id="new-cat-type" class="input-field input-sm" style="width:90px;"><option value="expense">지출</option><option value="income">수입</option></select>
            <input type="text" id="new-cat-name" class="input-field input-sm" placeholder="새 카테고리 이름" required>
            <button type="submit" class="btn-primary btn-sm">추가</button>
          </div>
        </form>
        <div>${rows}</div>
      `);
      document.getElementById('cat-add-form').onsubmit = async (e) => {
        e.preventDefault();
        await MMDB.put('categories', {
          id: MMDB.makeId('cat'),
          name: document.getElementById('new-cat-name').value.trim(),
          type: document.getElementById('new-cat-type').value,
          color: '#3182F6',
          isDefault: false
        });
        await app.reloadAll();
        app.openCategoryModal();
      };
    },
    async deleteCategory(id) {
      if (!confirm('카테고리를 삭제해도 기존 거래 기록은 유지(미분류 표시)됩니다. 삭제할까요?')) return;
      await MMDB.remove('categories', id);
      await app.reloadAll();
      app.openCategoryModal();
    }
  };

  function bindEvents() {
    document.querySelectorAll('[data-nav]').forEach((el) => {
      el.addEventListener('click', () => app.switchTab(el.dataset.nav));
    });
    document.querySelectorAll('[data-close-modal]').forEach((el) => {
      el.addEventListener('click', () => app.closeModal(el.dataset.closeModal));
    });

    document.getElementById('btn-month-prev').addEventListener('click', () => {
      app.state.currentMonth -= 1;
      if (app.state.currentMonth < 1) { app.state.currentMonth = 12; app.state.currentYear -= 1; }
      app.renderAll();
    });
    document.getElementById('btn-month-next').addEventListener('click', () => {
      app.state.currentMonth += 1;
      if (app.state.currentMonth > 12) { app.state.currentMonth = 1; app.state.currentYear += 1; }
      app.renderAll();
    });

    document.querySelectorAll('.seg-btn').forEach((btn) => {
      btn.addEventListener('click', () => {
        document.querySelectorAll('.seg-btn').forEach((b) => b.classList.remove('active'));
        btn.classList.add('active');
        app.state.txType = btn.dataset.txType;
        app.renderTxFormOptions();
      });
    });

    document.getElementById('btn-cancel-edit').addEventListener('click', () => app.cancelEditTx());

    // 금액 입력 시 실시간 천 단위 쉼표 표시
    document.getElementById('tx-amount').addEventListener('input', (e) => {
      const digits = e.target.value.replace(/[^0-9]/g, '');
      e.target.value = digits ? Number(digits).toLocaleString('ko-KR') : '';
    });

    document.getElementById('tx-form').addEventListener('submit', async (e) => {
      e.preventDefault();
      if (app.state.isSubmitting) return;
      app.state.isSubmitting = true;
      try {
        const amount = Math.round(Number(document.getElementById('tx-amount').value.replace(/,/g, '')) || 0);
        if (amount <= 0) {
          app.showToast('1원 이상의 금액을 입력해 주세요.');
          return;
        }
        const editId = document.getElementById('tx-edit-id').value;
        const type = app.state.txType;
        const date = document.getElementById('tx-date').value || getTodayKST();
        const title = document.getElementById('tx-title').value.trim();
        const memo = document.getElementById('tx-memo').value.trim();
        const accId = document.getElementById('tx-account').value;
        const toAccId = document.getElementById('tx-to-account').value;
        const catId = document.getElementById('tx-category').value;

        if (type === 'transfer' && accId === toAccId) {
          app.showToast('출금 계좌와 입금 계좌가 같을 수 없습니다.');
          return;
        }

        const nowIso = new Date().toISOString();
        const existing = editId ? app.data.transactions.find((t) => t.id === editId) : null;
        const record = {
          id: editId || MMDB.makeId('tx'),
          type,
          amount,
          date,
          categoryId: type === 'transfer' ? '' : catId,
          accountId: type === 'transfer' ? '' : accId,
          fromAccountId: type === 'transfer' ? accId : '',
          toAccountId: type === 'transfer' ? toAccId : '',
          title,
          memo,
          recurringId: existing ? existing.recurringId : '',
          createdAt: existing ? existing.createdAt : nowIso,
          updatedAt: nowIso
        };

        await MMDB.put('transactions', record);
        app.cancelEditTx();
        await app.reloadAll();
        app.showToast(editId ? '거래가 수정되었습니다.' : '거래가 저장되었습니다.');
        app.switchTab('home');
      } finally {
        app.state.isSubmitting = false;
      }
    });

    // 내역 필터 이벤트
    ['history-search', 'history-category-filter', 'history-account-filter', 'history-date-from', 'history-date-to'].forEach((id) => {
      document.getElementById(id).addEventListener('input', () => MMTx.renderHistory(app));
      document.getElementById(id).addEventListener('change', () => MMTx.renderHistory(app));
    });
    document.querySelectorAll('[data-filter-type]').forEach((chip) => {
      chip.addEventListener('click', () => {
        document.querySelectorAll('[data-filter-type]').forEach((c) => c.classList.remove('active'));
        chip.classList.add('active');
        app.state.historyTypeFilter = chip.dataset.filterType;
        MMTx.renderHistory(app);
      });
    });
    document.getElementById('btn-history-reset-filter').addEventListener('click', () => {
      document.getElementById('history-search').value = '';
      document.getElementById('history-category-filter').value = 'all';
      document.getElementById('history-account-filter').value = 'all';
      document.getElementById('history-date-from').value = '';
      document.getElementById('history-date-to').value = '';
      app.state.historyTypeFilter = 'all';
      document.querySelectorAll('[data-filter-type]').forEach((c) => c.classList.toggle('active', c.dataset.filterType === 'all'));
      MMTx.renderHistory(app);
    });

    // 모달 열기 버튼들
    document.getElementById('btn-open-settings').addEventListener('click', () => document.getElementById('settings-modal').classList.remove('hidden'));
    document.getElementById('btn-home-set-budget').addEventListener('click', () => app.openBudgetModal());
    document.getElementById('btn-stats-edit-budget').addEventListener('click', () => app.openBudgetModal());
    document.getElementById('btn-open-account-modal').addEventListener('click', () => app.openAccountModal());
    document.getElementById('btn-open-savings-modal').addEventListener('click', () => app.openSavingsModal());
    document.getElementById('btn-open-recurring-modal').addEventListener('click', () => app.openRecurringModal());
    document.getElementById('btn-open-category-modal').addEventListener('click', () => app.openCategoryModal());

    // 백업/복원/초기화
    document.getElementById('btn-export-json').addEventListener('click', () => MMBackup.exportJSON(app));
    document.getElementById('input-import-json').addEventListener('change', (e) => {
      MMBackup.importJSON(app, e.target.files[0]);
      e.target.value = '';
    });
    document.getElementById('btn-export-csv').addEventListener('click', () => MMBackup.exportCSV(app));
    document.getElementById('btn-reset-all-data').addEventListener('click', async () => {
      if (!confirm('정말로 모든 데이터를 삭제하고 초기화할까요? 이 작업은 되돌릴 수 없습니다.')) return;
      await MMDB.clearAll();
      await MMDB.seedDefaultsIfNeeded();
      await app.reloadAll();
      app.closeModal('settings-modal');
      app.showToast('모든 데이터가 초기화되었습니다.');
    });
  }

  async function init() {
    document.getElementById('tx-date').value = getTodayKST();
    bindEvents();
    await MMDB.openDB();
    await MMDB.seedDefaultsIfNeeded();
    await app.reloadAll();
    if ('serviceWorker' in navigator && location.protocol.startsWith('http')) {
      navigator.serviceWorker.register('./service-worker.js').catch(() => {});
    }
  }

  global.MM = app;
  document.addEventListener('DOMContentLoaded', init);
})(window);
