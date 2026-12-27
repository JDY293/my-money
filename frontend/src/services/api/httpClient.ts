import { APP_ENV } from '../config';

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

let accessToken: string | null = null;
let refreshPromise: Promise<string | null> | null = null;
let onAuthExpiredHandler: (() => void) | null = null;

export function setAccessToken(token: string | null): void {
  accessToken = token;
}

export function getAccessToken(): string | null {
  return accessToken;
}

export function setOnAuthExpired(handler: (() => void) | null): void {
  onAuthExpiredHandler = handler;
}

function defaultMessageForStatus(status: number): string {
  switch (status) {
    case 400:
      return '입력한 정보를 다시 확인해 주세요.';
    case 401:
      return '인증이 만료되었습니다. 다시 로그인해 주세요.';
    case 403:
      return '이 작업에 대한 접근 권한이 없습니다.';
    case 404:
      return '요청한 데이터를 찾을 수 없습니다.';
    case 409:
      return '이미 존재하거나 중복된 데이터입니다.';
    default:
      return status >= 500
        ? '서버 처리 중 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.'
        : `요청 처리에 실패했습니다 (${status}).`;
  }
}

export async function tryRefreshToken(): Promise<string | null> {
  if (!refreshPromise) {
    refreshPromise = fetch(`${APP_ENV.apiBaseUrl}/auth/refresh`, {
      method: 'POST',
      credentials: 'include',
    })
      .then(async (res) => {
        if (!res.ok) {
          accessToken = null;
          return null;
        }
        const data = (await res.json()) as { accessToken?: string };
        accessToken = data.accessToken ?? null;
        return accessToken;
      })
      .catch(() => {
        accessToken = null;
        return null;
      })
      .finally(() => {
        refreshPromise = null;
      });
  }
  return refreshPromise;
}

export async function apiRequest<T>(
  path: string,
  options: RequestInit = {},
  retryOn401 = true
): Promise<T> {
  const headers = new Headers(options.headers);
  if (options.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  if (accessToken) {
    headers.set('Authorization', `Bearer ${accessToken}`);
  }

  let res: Response;
  try {
    res = await fetch(`${APP_ENV.apiBaseUrl}${path}`, {
      ...options,
      headers,
      credentials: 'include',
    });
  } catch {
    throw new ApiError(
      0,
      'NETWORK_ERROR',
      '백엔드 API 서버에 연결할 수 없습니다. 네트워크 및 서버 실행 상태를 확인해 주세요.'
    );
  }

  if (res.status === 401 && retryOn401 && !path.startsWith('/auth/')) {
    const renewed = await tryRefreshToken();
    if (renewed) {
      return apiRequest<T>(path, options, false);
    }
    if (onAuthExpiredHandler) {
      onAuthExpiredHandler();
    }
  }

  if (!res.ok) {
    let code = `HTTP_${res.status}`;
    let message = defaultMessageForStatus(res.status);
    try {
      const body = (await res.json()) as { code?: string; message?: string };
      if (body.code) code = body.code;
      if (body.message) message = body.message;
    } catch {
      // keep status default message
    }
    throw new ApiError(res.status, code, message);
  }

  if (res.status === 204) return undefined as T;
  const contentType = res.headers.get('Content-Type') || '';
  if (contentType.includes('application/json')) {
    return (await res.json()) as T;
  }
  return (await res.text()) as T;
}
