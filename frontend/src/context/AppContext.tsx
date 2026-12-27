import React, { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { services } from '../services';
import { setOnAuthExpired } from '../services/api/httpClient';
import type { UserProfile } from '../types/domain';
import { getCurrentYearMonth, shiftYearMonth } from '../utils/format';

export interface ToastMessage {
  id: string;
  message: string;
  variant: 'default' | 'success' | 'error';
}

interface AppContextValue {
  user: UserProfile | null;
  authLoading: boolean;
  yearMonth: string;
  setYearMonth: (ym: string) => void;
  prevMonth: () => void;
  nextMonth: () => void;
  dataVersion: number;
  bumpDataVersion: () => void;
  setUser: (user: UserProfile | null) => void;
  logout: () => Promise<void>;
  toasts: ToastMessage[];
  showToast: (message: string, variant?: ToastMessage['variant']) => void;
}

const AppContext = createContext<AppContextValue | null>(null);

export const AppProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<UserProfile | null>(null);
  const [authLoading, setAuthLoading] = useState(true);
  const [yearMonth, setYearMonth] = useState(getCurrentYearMonth);
  const [dataVersion, setDataVersion] = useState(0);
  const [toasts, setToasts] = useState<ToastMessage[]>([]);

  useEffect(() => {
    let active = true;
    services.auth
      .getCurrentUser()
      .then((u) => {
        if (active) setUser(u);
      })
      .catch(() => {
        if (active) setUser(null);
      })
      .finally(() => {
        if (active) setAuthLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const showToast = useCallback((message: string, variant: ToastMessage['variant'] = 'default') => {
    const id = `${Date.now()}_${Math.random().toString(36).slice(2, 6)}`;
    setToasts((prev) => [...prev, { id, message, variant }]);
    window.setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id));
    }, 2800);
  }, []);

  useEffect(() => {
    setOnAuthExpired(() => {
      setUser(null);
      showToast('인증이 만료되었습니다. 다시 로그인해 주세요.', 'error');
    });
    return () => setOnAuthExpired(null);
  }, [showToast]);

  const prevMonth = useCallback(() => setYearMonth((ym) => shiftYearMonth(ym, -1)), []);
  const nextMonth = useCallback(() => setYearMonth((ym) => shiftYearMonth(ym, 1)), []);
  const bumpDataVersion = useCallback(() => setDataVersion((v) => v + 1), []);

  const logout = useCallback(async () => {
    try {
      await services.auth.logout();
    } finally {
      setUser(null);
      showToast('로그아웃되었습니다.', 'default');
    }
  }, [showToast]);

  return (
    <AppContext.Provider
      value={{
        user,
        authLoading,
        yearMonth,
        setYearMonth,
        prevMonth,
        nextMonth,
        dataVersion,
        bumpDataVersion,
        setUser,
        logout,
        toasts,
        showToast,
      }}
    >
      {children}
    </AppContext.Provider>
  );
};

export function useApp(): AppContextValue {
  const ctx = useContext(AppContext);
  if (!ctx) throw new Error('useApp must be used within AppProvider');
  return ctx;
}
