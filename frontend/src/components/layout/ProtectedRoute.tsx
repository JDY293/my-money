import React from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { useApp } from '../../context/AppContext';
import { SkeletonBlock } from '../ui';

export const ProtectedRoute: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const { user, authLoading, requiresReconsent } = useApp();
  const location = useLocation();

  if (authLoading) {
    return (
      <div style={{ padding: 24, maxWidth: 480, margin: '80px auto' }}>
        <SkeletonBlock height={28} width="60%" />
        <div style={{ height: 12 }} />
        <SkeletonBlock height={120} />
      </div>
    );
  }

  if (!user) {
    const next = encodeURIComponent(location.pathname + location.search);
    return <Navigate to={`/login?next=${next}`} replace />;
  }

  const allowedWithoutConsent =
    location.pathname === '/reconsent' ||
    location.pathname === '/settings/privacy' ||
    location.pathname === '/settings/withdraw';
  if (requiresReconsent && !allowedWithoutConsent) {
    return <Navigate to="/reconsent" replace />;
  }

  return <>{children}</>;
};
