import React, { useEffect } from 'react';
import { AlertCircle, Inbox, X } from 'lucide-react';
import type { BankConnectionStatus } from '../../types/domain';
import type { ToastMessage } from '../../context/AppContext';

export const Card: React.FC<{
  children: React.ReactNode;
  className?: string;
  onClick?: () => void;
}> = ({ children, className = '', onClick }) => (
  <div
    className={`card ${onClick ? 'card-clickable' : ''} ${className}`.trim()}
    onClick={onClick}
    role={onClick ? 'button' : undefined}
    tabIndex={onClick ? 0 : undefined}
    onKeyDown={
      onClick
        ? (e) => {
            if (e.key === 'Enter' || e.key === ' ') {
              e.preventDefault();
              onClick();
            }
          }
        : undefined
    }
  >
    {children}
  </div>
);

export const Button: React.FC<
  React.ButtonHTMLAttributes<HTMLButtonElement> & {
    variant?: 'primary' | 'secondary' | 'outline' | 'danger' | 'ghost' | 'link';
    size?: 'md' | 'sm';
    fullWidth?: boolean;
    loading?: boolean;
  }
> = ({
  variant = 'primary',
  size = 'md',
  fullWidth = false,
  loading = false,
  disabled,
  className = '',
  children,
  ...props
}) => (
  <button
    className={`btn btn-${variant} ${size === 'sm' ? 'btn-sm' : ''} ${fullWidth ? 'btn-full' : ''} ${className}`.trim()}
    disabled={disabled || loading}
    {...props}
  >
    {loading && <span className="spinner" aria-hidden="true" />}
    {children}
  </button>
);

export const Badge: React.FC<{
  variant?: 'success' | 'danger' | 'warning' | 'info' | 'neutral';
  children: React.ReactNode;
}> = ({ variant = 'neutral', children }) => (
  <span className={`badge badge-${variant}`}>{children}</span>
);

export const BankStatusBadge: React.FC<{ status: BankConnectionStatus }> = ({ status }) => {
  switch (status) {
    case 'PREPARING':
      return <Badge variant="info">연동 준비 중</Badge>;
    case 'MOCK_READY':
      return <Badge variant="warning">테스트 연동(Mock)</Badge>;
    case 'NOT_CONNECTED':
      return <Badge variant="neutral">미연동</Badge>;
    case 'CONNECTING':
      return <Badge variant="info">연동 진행 중</Badge>;
    case 'CONNECTED':
      return <Badge variant="success">연동 완료</Badge>;
    case 'SYNCING':
      return (
        <Badge variant="info">
          <span className="spinner" aria-hidden="true" />
          동기화 중
        </Badge>
      );
    case 'EXPIRED':
      return <Badge variant="warning">인증 만료</Badge>;
    case 'ERROR':
      return <Badge variant="danger">오류 발생</Badge>;
    default:
      return <Badge variant="neutral">미연동</Badge>;
  }
};

export const ProgressBar: React.FC<{ value: number; danger?: boolean }> = ({ value, danger }) => {
  const clamped = Math.max(0, Math.min(100, value));
  return (
    <div className="progress-track" role="progressbar" aria-valuenow={value} aria-valuemin={0} aria-valuemax={100}>
      <div className={`progress-fill ${danger ? 'danger' : ''}`} style={{ width: `${clamped}%` }} />
    </div>
  );
};

export const Toggle: React.FC<{
  checked: boolean;
  onChange: (next: boolean) => void;
  label: string;
  disabled?: boolean;
}> = ({ checked, onChange, label, disabled }) => (
  <button
    type="button"
    role="switch"
    aria-checked={checked}
    aria-label={label}
    disabled={disabled}
    className="toggle"
    onClick={() => onChange(!checked)}
  >
    <span className="toggle-thumb" />
  </button>
);

export const SkeletonBlock: React.FC<{ height?: number; width?: string }> = ({
  height = 20,
  width = '100%',
}) => <div className="skeleton" style={{ height, width }} aria-hidden="true" />;

export const EmptyState: React.FC<{
  title: string;
  description?: string;
  action?: React.ReactNode;
}> = ({ title, description, action }) => (
  <div className="state-box">
    <Inbox size={32} color="var(--text-muted)" aria-hidden="true" />
    <p className="state-title">{title}</p>
    {description && <p className="state-desc">{description}</p>}
    {action}
  </div>
);

export const ErrorState: React.FC<{
  title?: string;
  message: string;
  onRetry?: () => void;
}> = ({ title = '데이터를 불러오지 못했습니다.', message, onRetry }) => (
  <div className="state-box" role="alert">
    <AlertCircle size={32} color="var(--expense)" aria-hidden="true" />
    <p className="state-title">{title}</p>
    <p className="state-desc">{message}</p>
    {onRetry && (
      <Button variant="outline" size="sm" onClick={onRetry}>
        다시 시도
      </Button>
    )}
  </div>
);

export const Modal: React.FC<{
  open: boolean;
  title: string;
  onClose: () => void;
  children: React.ReactNode;
}> = ({ open, title, onClose, children }) => {
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  if (!open) return null;
  return (
    <div className="overlay-root modal-mode" role="dialog" aria-modal="true" aria-label={title}>
      <div className="overlay-backdrop" onClick={onClose} />
      <div className="modal-panel">
        <div className="sheet-handle mobile-only" aria-hidden="true" />
        <div className="card-header">
          <h2 className="card-title">{title}</h2>
          <button type="button" className="icon-btn" aria-label="닫기" onClick={onClose}>
            <X size={20} />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
};

export const Drawer: React.FC<{
  open: boolean;
  title: string;
  onClose: () => void;
  children: React.ReactNode;
}> = ({ open, title, onClose, children }) => {
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  if (!open) return null;
  return (
    <div className="overlay-root drawer-mode" role="dialog" aria-modal="true" aria-label={title}>
      <div className="overlay-backdrop" onClick={onClose} />
      <div className="drawer-panel">
        <div className="card-header">
          <h2 className="card-title">{title}</h2>
          <button type="button" className="icon-btn" aria-label="닫기" onClick={onClose}>
            <X size={20} />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
};

export const ToastHost: React.FC<{ toasts: ToastMessage[] }> = ({ toasts }) => {
  if (toasts.length === 0) return null;
  return (
    <div className="toast-container" aria-live="polite" aria-atomic="true">
      {toasts.map((t) => (
        <div key={t.id} className={`toast toast-${t.variant}`}>
          {t.message}
        </div>
      ))}
    </div>
  );
};

export const PageHeader: React.FC<{
  title: string;
  description?: string;
  actions?: React.ReactNode;
}> = ({ title, description, actions }) => (
  <div className="page-header">
    <div>
      <h1 className="page-title">{title}</h1>
      {description && <p className="page-description">{description}</p>}
    </div>
    {actions && <div className="row-wrap">{actions}</div>}
  </div>
);
