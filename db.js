(function (global) {
  'use strict';

  const DB_NAME = 'MY_MONEY_DB';
  const DB_VERSION = 1;
  const STORES = [
    'transactions',
    'categories',
    'accounts',
    'budgets',
    'recurring',
    'recurringOccurrences',
    'savingsGoals',
    'settings'
  ];

  let dbPromise = null;

  function openDB() {
    if (dbPromise) return dbPromise;
    dbPromise = new Promise((resolve, reject) => {
      const req = indexedDB.open(DB_NAME, DB_VERSION);
      req.onupgradeneeded = (e) => {
        const db = e.target.result;
        STORES.forEach((name) => {
          if (!db.objectStoreNames.contains(name)) {
            db.createObjectStore(name, { keyPath: 'id' });
          }
        });
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
    return dbPromise;
  }

  function makeId(prefix) {
    return `${prefix}_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
  }

  async function getAll(storeName) {
    const db = await openDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(storeName, 'readonly');
      const req = tx.objectStore(storeName).getAll();
      req.onsuccess = () => resolve(req.result || []);
      req.onerror = () => reject(req.error);
    });
  }

  async function put(storeName, item) {
    const db = await openDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(storeName, 'readwrite');
      const req = tx.objectStore(storeName).put(item);
      req.onsuccess = () => resolve(item);
      req.onerror = () => reject(req.error);
    });
  }

  async function remove(storeName, id) {
    const db = await openDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(storeName, 'readwrite');
      const req = tx.objectStore(storeName).delete(id);
      req.onsuccess = () => resolve();
      req.onerror = () => reject(req.error);
    });
  }

  async function clearStore(storeName) {
    const db = await openDB();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(storeName, 'readwrite');
      const req = tx.objectStore(storeName).clear();
      req.onsuccess = () => resolve();
      req.onerror = () => reject(req.error);
    });
  }

  async function clearAll() {
    for (const s of STORES) {
      await clearStore(s);
    }
  }

  async function seedDefaultsIfNeeded() {
    const existingCats = await getAll('categories');
    if (existingCats.length === 0) {
      const incomeCats = [
        { name: '월급', color: '#0F9D58' },
        { name: '부수입', color: '#34D399' },
        { name: '용돈', color: '#10B981' },
        { name: '금융수익', color: '#059669' },
        { name: '기타', color: '#6B7684' }
      ];
      const expenseCats = [
        { name: '식비', color: '#E53935' },
        { name: '카페·간식', color: '#F59E0B' },
        { name: '교통', color: '#3B82F6' },
        { name: '쇼핑', color: '#8B5CF6' },
        { name: '주거·통신', color: '#0EA5E9' },
        { name: '생활용품', color: '#14B8A6' },
        { name: '의료·건강', color: '#EC4899' },
        { name: '문화·여가', color: '#6366F1' },
        { name: '경조사', color: '#F97316' },
        { name: '기타', color: '#6B7684' }
      ];
      for (let i = 0; i < incomeCats.length; i++) {
        await put('categories', {
          id: `cat_in_${i + 1}`,
          name: incomeCats[i].name,
          type: 'income',
          color: incomeCats[i].color,
          isDefault: true
        });
      }
      for (let i = 0; i < expenseCats.length; i++) {
        await put('categories', {
          id: `cat_ex_${i + 1}`,
          name: expenseCats[i].name,
          type: 'expense',
          color: expenseCats[i].color,
          isDefault: true
        });
      }
    }

    const existingAccs = await getAll('accounts');
    if (existingAccs.length === 0) {
      const defaults = [
        { id: 'acc_cash', name: '현금', type: '현금', initialBalance: 0, isActive: true },
        { id: 'acc_bank', name: '입출금 통장', type: '입출금 통장', initialBalance: 0, isActive: true },
        { id: 'acc_save', name: '저축·예금', type: '저축·예금', initialBalance: 0, isActive: true }
      ];
      for (const a of defaults) {
        await put('accounts', { ...a, createdAt: new Date().toISOString() });
      }
    }

    const existingSettings = await getAll('settings');
    if (existingSettings.length === 0) {
      await put('settings', { id: 'main', currency: 'KRW', theme: 'light', version: '1.0.0' });
    }
  }

  global.MMDB = {
    STORES,
    openDB,
    makeId,
    getAll,
    put,
    remove,
    clearStore,
    clearAll,
    seedDefaultsIfNeeded
  };
})(window);
