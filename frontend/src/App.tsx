import React from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { AppShell } from './components/layout/AppShell';
import { ProtectedRoute } from './components/layout/ProtectedRoute';
import { ToastHost, SkeletonBlock } from './components/ui';
import { AppProvider, useApp } from './context/AppContext';
import { ForgotPasswordPage } from './pages/auth/ForgotPasswordPage';
import { LoginPage } from './pages/auth/LoginPage';
import { ResetPasswordPage } from './pages/auth/ResetPasswordPage';
import { SignupPage } from './pages/auth/SignupPage';
import { VerifyEmailPage } from './pages/auth/VerifyEmailPage';
import { BanksPage } from './pages/banks/BanksPage';
import { ConnectedAccountsPage } from './pages/banks/ConnectedAccountsPage';
import { ReconnectBankPage } from './pages/banks/ReconnectBankPage';
import { SyncHistoryPage } from './pages/banks/SyncHistoryPage';
import { SyncManagementPage } from './pages/banks/SyncManagementPage';
import { AccountDetailPage } from './pages/ledger/AccountDetailPage';
import { AnalyticsPage } from './pages/ledger/AnalyticsPage';
import { AssetsPage } from './pages/ledger/AssetsPage';
import { BudgetsPage } from './pages/ledger/BudgetsPage';
import { CategoriesPage } from './pages/ledger/CategoriesPage';
import { DashboardPage } from './pages/ledger/DashboardPage';
import { ImportKakaoBankPage } from './pages/ledger/ImportKakaoBankPage';
import { RecurringPage } from './pages/ledger/RecurringPage';
import { SavingsPage } from './pages/ledger/SavingsPage';
import { TransactionFormPage } from './pages/ledger/TransactionFormPage';
import { TransactionsPage } from './pages/ledger/TransactionsPage';
import { DataManagementPage } from './pages/settings/DataManagementPage';
import { PrivacyPage } from './pages/settings/PrivacyPage';
import { ProfilePage } from './pages/settings/ProfilePage';
import { SecurityPage } from './pages/settings/SecurityPage';
import { WithdrawPage } from './pages/settings/WithdrawPage';

export const AuthRedirect: React.FC = () => {
  const { user, authLoading } = useApp();

  if (authLoading) {
    return (
      <div style={{ padding: 24, maxWidth: 480, margin: '80px auto' }}>
        <SkeletonBlock height={28} width="60%" />
        <div style={{ height: 12 }} />
        <SkeletonBlock height={120} />
      </div>
    );
  }

  return <Navigate to={user ? '/dashboard' : '/login'} replace />;
};

const AppRoutes: React.FC = () => {
  const { toasts } = useApp();

  return (
    <>
      <Routes>
        {/* Auth */}
        <Route path="/login" element={<LoginPage />} />
        <Route path="/signup" element={<SignupPage />} />
        <Route path="/verify-email" element={<VerifyEmailPage />} />
        <Route path="/forgot-password" element={<ForgotPasswordPage />} />
        <Route path="/reset-password" element={<ResetPasswordPage />} />

        {/* Protected App */}
        <Route
          element={
            <ProtectedRoute>
              <AppShell />
            </ProtectedRoute>
          }
        >
          <Route path="/dashboard" element={<DashboardPage />} />
          <Route path="/transactions" element={<TransactionsPage />} />
          <Route path="/transactions/new" element={<TransactionFormPage />} />
          <Route path="/transactions/:id/edit" element={<TransactionFormPage />} />
          <Route path="/transactions/import" element={<ImportKakaoBankPage />} />
          <Route path="/analytics" element={<AnalyticsPage />} />
          <Route path="/assets" element={<AssetsPage />} />
          <Route path="/assets/:accountId" element={<AccountDetailPage />} />
          <Route path="/budgets" element={<BudgetsPage />} />
          <Route path="/recurring" element={<RecurringPage />} />
          <Route path="/savings" element={<SavingsPage />} />

          <Route path="/banks" element={<BanksPage />} />
          <Route path="/banks/connected" element={<ConnectedAccountsPage />} />
          <Route path="/banks/sync" element={<SyncManagementPage />} />
          <Route path="/banks/sync/history" element={<SyncHistoryPage />} />
          <Route path="/banks/reconnect/:connectionId" element={<ReconnectBankPage />} />

          <Route path="/settings/categories" element={<CategoriesPage />} />
          <Route path="/settings/profile" element={<ProfilePage />} />
          <Route path="/settings/security" element={<SecurityPage />} />
          <Route path="/settings/privacy" element={<PrivacyPage />} />
          <Route path="/settings/data" element={<DataManagementPage />} />
          <Route path="/settings/withdraw" element={<WithdrawPage />} />
        </Route>

        <Route path="/" element={<AuthRedirect />} />
        <Route path="*" element={<AuthRedirect />} />
      </Routes>
      <ToastHost toasts={toasts} />
    </>
  );
};

export const App: React.FC = () => (
  <BrowserRouter basename={import.meta.env.BASE_URL}>
    <AppProvider>
      <AppRoutes />
    </AppProvider>
  </BrowserRouter>
);

export default App;
