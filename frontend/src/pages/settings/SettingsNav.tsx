import React from 'react';
import { NavLink } from 'react-router-dom';

const ITEMS = [
  { to: '/settings/profile', label: '내 정보' },
  { to: '/settings/security', label: '보안 설정' },
  { to: '/settings/privacy', label: '개인정보 및 약관' },
  { to: '/settings/data', label: '데이터 관리' },
  { to: '/settings/categories', label: '카테고리 관리' },
  { to: '/settings/withdraw', label: '회원 탈퇴' },
];

export const SettingsLayout: React.FC<{ children: React.ReactNode }> = ({ children }) => (
  <div className="settings-layout">
    <nav className="settings-nav" aria-label="설정 메뉴">
      {ITEMS.map((item) => (
        <NavLink
          key={item.to}
          to={item.to}
          className={({ isActive }) => `settings-nav-link ${isActive ? 'active' : ''}`}
        >
          {item.label}
        </NavLink>
      ))}
    </nav>
    <div className="stack-md" style={{ minWidth: 0 }}>{children}</div>
  </div>
);
