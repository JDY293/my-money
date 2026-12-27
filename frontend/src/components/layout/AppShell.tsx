import React, { useState } from 'react';
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import {
  BarChart3,
  Building2,
  ChevronLeft,
  ChevronRight,
  CreditCard,
  LayoutDashboard,
  ListOrdered,
  LogOut,
  Menu,
  PiggyBank,
  Plus,
  RefreshCw,
  Repeat,
  Settings,
  Tag,
  Target,
  Wallet,
} from 'lucide-react';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import { formatYearMonthLabel } from '../../utils/format';
import { Badge, Button, Modal } from '../ui';

const ROUTE_TITLES: Array<{ match: (p: string) => boolean; title: string; showMonthPicker?: boolean }> = [
  { match: (p) => p === '/dashboard', title: '대시보드', showMonthPicker: true },
  { match: (p) => p === '/transactions', title: '거래내역', showMonthPicker: true },
  { match: (p) => p === '/transactions/new', title: '거래 등록' },
  { match: (p) => p.startsWith('/transactions/') && p.endsWith('/edit'), title: '거래 수정' },
  { match: (p) => p === '/transactions/import', title: '카카오뱅크 엑셀 가져오기' },
  { match: (p) => p === '/analytics', title: '통계 및 분석', showMonthPicker: true },
  { match: (p) => p === '/assets', title: '자산 및 계좌 관리' },
  { match: (p) => p.startsWith('/assets/'), title: '계좌 상세 정보' },
  { match: (p) => p === '/budgets', title: '예산 관리', showMonthPicker: true },
  { match: (p) => p === '/recurring', title: '반복 거래 관리' },
  { match: (p) => p === '/savings', title: '저축 목표 관리' },
  { match: (p) => p === '/banks', title: '은행 선택 및 계좌 연동' },
  { match: (p) => p === '/banks/connected', title: '연결된 계좌 목록' },
  { match: (p) => p === '/banks/sync', title: '계좌 동기화 관리' },
  { match: (p) => p === '/banks/sync/history', title: '동기화 이력' },
  { match: (p) => p.startsWith('/banks/reconnect/'), title: '금융 인증 재연결' },
  { match: (p) => p === '/settings/categories', title: '카테고리 관리' },
  { match: (p) => p === '/settings/profile', title: '내 정보' },
  { match: (p) => p === '/settings/security', title: '보안 설정' },
  { match: (p) => p === '/settings/privacy', title: '개인정보 및 약관' },
  { match: (p) => p === '/settings/data', title: '데이터 관리' },
  { match: (p) => p === '/settings/withdraw', title: '회원 탈퇴' },
];

const SIDEBAR_GROUPS = [
  {
    title: '메인',
    items: [
      { to: '/dashboard', label: '대시보드', icon: LayoutDashboard },
      { to: '/transactions', label: '거래내역', icon: ListOrdered },
      { to: '/analytics', label: '통계', icon: BarChart3 },
    ],
  },
  {
    title: '자산 & 계획',
    items: [
      { to: '/assets', label: '자산 및 계좌', icon: Wallet },
      { to: '/budgets', label: '예산 관리', icon: Target },
      { to: '/recurring', label: '반복 거래', icon: Repeat },
      { to: '/savings', label: '저축 목표', icon: PiggyBank },
    ],
  },
  {
    title: '금융 연동',
    items: [
      { to: '/banks', label: '계좌 연동', icon: Building2 },
      { to: '/banks/connected', label: '연결된 계좌', icon: CreditCard },
      { to: '/banks/sync', label: '동기화 관리', icon: RefreshCw },
    ],
  },
  {
    title: '설정',
    items: [
      { to: '/settings/categories', label: '카테고리 관리', icon: Tag },
      { to: '/settings/profile', label: '설정', icon: Settings },
    ],
  },
];

export const AppShell: React.FC = () => {
  const { user, yearMonth, prevMonth, nextMonth, logout } = useApp();
  const location = useLocation();
  const navigate = useNavigate();
  const [moreOpen, setMoreOpen] = useState(false);

  const meta = ROUTE_TITLES.find((r) => r.match(location.pathname)) ?? {
    title: 'MY-MONEY',
    showMonthPicker: false,
  };

  React.useEffect(() => {
    document.title = `${meta.title} · MY-MONEY`;
  }, [meta.title]);

  const handleLogout = async () => {
    if (!window.confirm('로그아웃할까요?')) return;
    setMoreOpen(false);
    await logout();
    navigate('/login', { replace: true });
  };

  const goFromMore = (path: string) => {
    setMoreOpen(false);
    navigate(path);
  };

  return (
    <div className="app-shell">
      {/* PC Left Sidebar */}
      <aside className="sidebar" aria-label="주 메뉴">
        <NavLink to="/dashboard" className="sidebar-brand">
          <span className="brand-mark" aria-hidden="true">₩</span>
          <span>MY-MONEY</span>
        </NavLink>

        {SIDEBAR_GROUPS.map((group) => (
          <div className="sidebar-group" key={group.title}>
            <div className="sidebar-group-title">{group.title}</div>
            {group.items.map((item) => {
              const Icon = item.icon;
              return (
                <NavLink
                  key={item.to}
                  to={item.to}
                  end={item.to === '/banks' || item.to === '/banks/sync' || item.to === '/assets'}
                  className={({ isActive }) => `sidebar-link ${isActive ? 'active' : ''}`}
                >
                  <Icon size={18} strokeWidth={1.75} aria-hidden="true" />
                  <span>{item.label}</span>
                </NavLink>
              );
            })}
          </div>
        ))}

        <div className="sidebar-footer">
          <Button variant="primary" fullWidth onClick={() => navigate('/transactions/new')}>
            <Plus size={16} aria-hidden="true" />
            거래 등록
          </Button>
          <div className="sidebar-user">
            <div style={{ minWidth: 0 }}>
              <div className="font-semibold truncate" style={{ fontSize: 13 }}>
                {user?.displayName ?? '사용자'}
              </div>
              <div className="text-muted truncate" style={{ fontSize: 11 }}>
                {user?.email ?? ''}
              </div>
            </div>
            <button type="button" className="icon-btn" aria-label="로그아웃" onClick={handleLogout}>
              <LogOut size={18} />
            </button>
          </div>
        </div>
      </aside>

      {/* Main Content Area */}
      <div className="app-main-wrap">
        <header className="app-header">
          <div className="header-left">
            <NavLink to="/dashboard" className="header-brand-mobile">
              <span className="brand-mark" aria-hidden="true">₩</span>
              <span>MY-MONEY</span>
            </NavLink>
            <h1 className="header-page-title">{meta.title}</h1>
            {services.isMockMode && (
              <span className="header-pc-only">
                <Badge variant="warning">개발 Mock 모드</Badge>
              </span>
            )}
          </div>

          <div className="header-right">
            {meta.showMonthPicker && (
              <div className="month-picker" aria-label="조회 월 선택">
                <button type="button" className="month-picker-btn" aria-label="이전 달" onClick={prevMonth}>
                  <ChevronLeft size={16} />
                </button>
                <span className="month-picker-label">{formatYearMonthLabel(yearMonth)}</span>
                <button type="button" className="month-picker-btn" aria-label="다음 달" onClick={nextMonth}>
                  <ChevronRight size={16} />
                </button>
              </div>
            )}
            <Button
              variant="primary"
              size="sm"
              className="header-pc-only"
              onClick={() => navigate('/transactions/new')}
            >
              <Plus size={14} aria-hidden="true" />
              거래 등록
            </Button>
          </div>
        </header>

        <main className="app-content" id="main-content">
          <Outlet />
        </main>
      </div>

      {/* Mobile Bottom Navigation (5 Tabs) */}
      <nav className="bottom-nav" aria-label="하단 내비게이션">
        <NavLink to="/dashboard" className={({ isActive }) => `bottom-nav-item ${isActive ? 'active' : ''}`}>
          <LayoutDashboard size={20} strokeWidth={1.75} aria-hidden="true" />
          <span>홈</span>
        </NavLink>
        <NavLink to="/transactions" className={({ isActive }) => `bottom-nav-item ${isActive ? 'active' : ''}`}>
          <ListOrdered size={20} strokeWidth={1.75} aria-hidden="true" />
          <span>내역</span>
        </NavLink>
        <button
          type="button"
          className="bottom-nav-item"
          aria-label="거래 등록"
          onClick={() => navigate('/transactions/new')}
        >
          <span className="bottom-nav-add-circle">
            <Plus size={20} strokeWidth={2.2} aria-hidden="true" />
          </span>
        </button>
        <NavLink to="/assets" className={({ isActive }) => `bottom-nav-item ${isActive ? 'active' : ''}`}>
          <Wallet size={20} strokeWidth={1.75} aria-hidden="true" />
          <span>자산</span>
        </NavLink>
        <button
          type="button"
          className={`bottom-nav-item ${moreOpen ? 'active' : ''}`}
          aria-label="전체 메뉴"
          onClick={() => setMoreOpen(true)}
        >
          <Menu size={20} strokeWidth={1.75} aria-hidden="true" />
          <span>전체</span>
        </button>
      </nav>

      {/* Mobile More Bottom Sheet */}
      <Modal open={moreOpen} title="전체 메뉴" onClose={() => setMoreOpen(false)}>
        <div className="stack-md">
          {services.isMockMode && (
            <div className="banner banner-warning">
              <span>개발 환경 Mock 데이터 모드입니다. 실제 금융 API는 연결되어 있지 않습니다.</span>
            </div>
          )}
          <div className="stack-sm">
            <div className="sidebar-group-title" style={{ padding: 0 }}>계획 & 분석</div>
            <div className="grid-2">
              <Button variant="outline" onClick={() => goFromMore('/analytics')}>통계 및 분석</Button>
              <Button variant="outline" onClick={() => goFromMore('/budgets')}>예산 관리</Button>
              <Button variant="outline" onClick={() => goFromMore('/recurring')}>반복 거래</Button>
              <Button variant="outline" onClick={() => goFromMore('/savings')}>저축 목표</Button>
            </div>
          </div>
          <div className="stack-sm">
            <div className="sidebar-group-title" style={{ padding: 0 }}>금융 연동</div>
            <div className="grid-2">
              <Button variant="outline" onClick={() => goFromMore('/banks')}>계좌 연동</Button>
              <Button variant="outline" onClick={() => goFromMore('/banks/connected')}>연결된 계좌</Button>
              <Button variant="outline" onClick={() => goFromMore('/banks/sync')}>동기화 관리</Button>
              <Button variant="outline" onClick={() => goFromMore('/transactions/import')}>엑셀 가져오기</Button>
            </div>
          </div>
          <div className="stack-sm">
            <div className="sidebar-group-title" style={{ padding: 0 }}>설정 및 계정</div>
            <div className="grid-2">
              <Button variant="outline" onClick={() => goFromMore('/settings/categories')}>카테고리 관리</Button>
              <Button variant="outline" onClick={() => goFromMore('/settings/data')}>데이터 관리</Button>
              <Button variant="outline" onClick={() => goFromMore('/settings/profile')}>내 정보</Button>
              <Button variant="outline" onClick={() => goFromMore('/settings/security')}>보안 설정</Button>
            </div>
            <Button variant="danger" fullWidth onClick={handleLogout}>
              <LogOut size={16} aria-hidden="true" />
              로그아웃
            </Button>
          </div>
        </div>
      </Modal>
    </div>
  );
};
