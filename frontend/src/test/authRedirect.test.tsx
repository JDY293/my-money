// @vitest-environment jsdom
import React from 'react';
import { describe, expect, it, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { AppProvider } from '../context/AppContext';
import { AuthRedirect } from '../App';
import { LoginPage } from '../pages/auth/LoginPage';
import { services } from '../services';
import type { UserProfile } from '../types/domain';

const TEST_USER: UserProfile = {
  id: 'u-1',
  email: 'test@example.com',
  displayName: '테스트 사용자',
  emailVerified: true,
  currency: 'KRW',
  theme: 'light',
  createdAt: '2026-01-01T00:00:00Z',
  isMockSession: false,
};

const LocationProbe: React.FC = () => {
  const location = useLocation();
  return <div data-testid="loc">{location.pathname}{location.search}</div>;
};

describe('Auth initialization redirect regression tests', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('A: does not redirect to /login while authLoading is true on /', () => {
    vi.spyOn(services.auth, 'getCurrentUser').mockReturnValue(new Promise(() => {}));

    render(
      <MemoryRouter initialEntries={['/']}>
        <AppProvider>
          <LocationProbe />
          <Routes>
            <Route path="/login" element={<div>LOGIN_VIEW</div>} />
            <Route path="/dashboard" element={<div>DASHBOARD_VIEW</div>} />
            <Route path="/" element={<AuthRedirect />} />
          </Routes>
        </AppProvider>
      </MemoryRouter>
    );

    expect(screen.getByTestId('loc').textContent).toBe('/');
    expect(screen.queryByText('LOGIN_VIEW')).not.toBeInTheDocument();
  });

  it('B: redirects / to /dashboard once auth resolves with a user', async () => {
    let resolveUser!: (u: UserProfile | null) => void;
    vi.spyOn(services.auth, 'getCurrentUser').mockReturnValue(
      new Promise((res) => {
        resolveUser = res;
      })
    );

    render(
      <MemoryRouter initialEntries={['/']}>
        <AppProvider>
          <LocationProbe />
          <Routes>
            <Route path="/login" element={<div>LOGIN_VIEW</div>} />
            <Route path="/dashboard" element={<div>DASHBOARD_VIEW</div>} />
            <Route path="/" element={<AuthRedirect />} />
          </Routes>
        </AppProvider>
      </MemoryRouter>
    );

    expect(screen.getByTestId('loc').textContent).toBe('/');
    resolveUser(TEST_USER);
    await waitFor(() => expect(screen.getByTestId('loc').textContent).toBe('/dashboard'));
    expect(screen.getByText('DASHBOARD_VIEW')).toBeInTheDocument();
  });

  it('C: redirects / to /login once auth resolves with null', async () => {
    let resolveUser!: (u: UserProfile | null) => void;
    vi.spyOn(services.auth, 'getCurrentUser').mockReturnValue(
      new Promise((res) => {
        resolveUser = res;
      })
    );

    render(
      <MemoryRouter initialEntries={['/']}>
        <AppProvider>
          <LocationProbe />
          <Routes>
            <Route path="/login" element={<div>LOGIN_VIEW</div>} />
            <Route path="/dashboard" element={<div>DASHBOARD_VIEW</div>} />
            <Route path="/" element={<AuthRedirect />} />
          </Routes>
        </AppProvider>
      </MemoryRouter>
    );

    expect(screen.getByTestId('loc').textContent).toBe('/');
    resolveUser(null);
    await waitFor(() => expect(screen.getByTestId('loc').textContent).toBe('/login'));
    expect(screen.getByText('LOGIN_VIEW')).toBeInTheDocument();
  });

  it('D: redirects authenticated user from /login to /dashboard', async () => {
    vi.spyOn(services.auth, 'getCurrentUser').mockResolvedValue(TEST_USER);

    render(
      <MemoryRouter initialEntries={['/login']}>
        <AppProvider>
          <LocationProbe />
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/dashboard" element={<div>DASHBOARD_VIEW</div>} />
          </Routes>
        </AppProvider>
      </MemoryRouter>
    );

    await waitFor(() => expect(screen.getByTestId('loc').textContent).toBe('/dashboard'));
    expect(screen.getByText('DASHBOARD_VIEW')).toBeInTheDocument();
  });

  it('E: renders LoginPage form when unauthenticated on /login', async () => {
    vi.spyOn(services.auth, 'getCurrentUser').mockResolvedValue(null);

    render(
      <MemoryRouter initialEntries={['/login']}>
        <AppProvider>
          <LocationProbe />
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/dashboard" element={<div>DASHBOARD_VIEW</div>} />
          </Routes>
        </AppProvider>
      </MemoryRouter>
    );

    expect(await screen.findByLabelText('이메일')).toBeInTheDocument();
    expect(screen.getByTestId('loc').textContent).toBe('/login');
  });

  it('F: prevents open redirect on ?next=//evil.example.com and falls back to /dashboard', async () => {
    vi.spyOn(services.auth, 'getCurrentUser').mockResolvedValue(TEST_USER);

    render(
      <MemoryRouter initialEntries={['/login?next=//evil.example.com']}>
        <AppProvider>
          <LocationProbe />
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/dashboard" element={<div>DASHBOARD_VIEW</div>} />
          </Routes>
        </AppProvider>
      </MemoryRouter>
    );

    await waitFor(() => expect(screen.getByTestId('loc').textContent).toBe('/dashboard'));
  });
});
