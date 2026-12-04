const API_TOKEN_STORAGE_KEY = 'autosinin-api-token';
const API_BASE_STORAGE_KEY = 'autosinin-api-base';

export function isNativeShell(): boolean {
  try {
    const w = window as unknown as {
      Capacitor?: { isNativePlatform?: () => boolean };
      __TAURI_INTERNALS__?: unknown;
      __TAURI__?: unknown;
    };
    if (w.Capacitor?.isNativePlatform?.() || w.Capacitor) return true;
    if (w.__TAURI_INTERNALS__ || w.__TAURI__) return true;
    const proto = window.location.protocol;
    return proto === 'capacitor:' || proto === 'tauri:' || proto === 'file:';
  } catch {
    return false;
  }
}

function normalizeBaseUrl(raw: string): string {
  return raw.trim().replace(/\/+$/, '');
}

export function readApiBaseUrl(): string {
  try {
    const params = new URLSearchParams(window.location.search);
    const fromUrl = params.get('server')?.trim();
    if (fromUrl) {
      const normalized = normalizeBaseUrl(fromUrl);
      localStorage.setItem(API_BASE_STORAGE_KEY, normalized);
      params.delete('server');
      const qs = params.toString();
      const nextUrl = qs ? `${window.location.pathname}?${qs}` : window.location.pathname;
      window.history.replaceState(null, '', nextUrl);
      return normalized;
    }
    return normalizeBaseUrl(localStorage.getItem(API_BASE_STORAGE_KEY) ?? '');
  } catch {
    return '';
  }
}

export function saveApiBaseUrl(url: string): void {
  try {
    const normalized = normalizeBaseUrl(url);
    if (normalized) {
      localStorage.setItem(API_BASE_STORAGE_KEY, normalized);
    } else {
      localStorage.removeItem(API_BASE_STORAGE_KEY);
    }
  } catch {
    // ignore storage errors
  }
}

export function resolveApiUrl(path: string): string {
  if (/^https?:\/\//i.test(path)) return path;
  const base = readApiBaseUrl();
  if (!base) return path;
  return `${base}${path.startsWith('/') ? path : `/${path}`}`;
}

export function readApiToken(): string {
  try {
    const params = new URLSearchParams(window.location.search);
    const fromUrl = params.get('token')?.trim();
    if (fromUrl) {
      localStorage.setItem(API_TOKEN_STORAGE_KEY, fromUrl);
      params.delete('token');
      const qs = params.toString();
      const nextUrl = qs ? `${window.location.pathname}?${qs}` : window.location.pathname;
      window.history.replaceState(null, '', nextUrl);
      return fromUrl;
    }
    return localStorage.getItem(API_TOKEN_STORAGE_KEY)?.trim() ?? '';
  } catch {
    return '';
  }
}

export function saveApiToken(token: string): void {
  try {
    const trimmed = token.trim();
    if (trimmed) {
      localStorage.setItem(API_TOKEN_STORAGE_KEY, trimmed);
    } else {
      localStorage.removeItem(API_TOKEN_STORAGE_KEY);
    }
  } catch {
    // ignore storage errors
  }
}

export function authHeaders(existing?: HeadersInit): Record<string, string> {
  const result: Record<string, string> = {};
  if (existing) {
    new Headers(existing).forEach((value, key) => {
      result[key] = value;
    });
  }
  const token = readApiToken();
  const hasAuth = Object.keys(result).some((k) => k.toLowerCase() === 'authorization');
  if (token && !hasAuth) {
    result.Authorization = `Bearer ${token}`;
  }
  return result;
}

export function extractErrorMessage(data: unknown, status: number): string {
  if (typeof data === 'object' && data && 'error' in data) {
    return String((data as { error: unknown }).error);
  }
  return `HTTP ${status}`;
}

export async function parseResponseBody(res: Response): Promise<unknown> {
  const text = await res.text();
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

export async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(resolveApiUrl(path), { ...init, headers: authHeaders(init?.headers) });
  const data = await parseResponseBody(res);
  if (!res.ok) {
    throw new Error(extractErrorMessage(data, res.status));
  }
  if (typeof data === 'string' && /^\s*(<!doctype\s+html|<html)/i.test(data)) {
    throw new Error('接口返回了网页而非 JSON 数据，请检查后端服务器地址配置');
  }
  return data as T;
}

export function postJson<T>(path: string, body?: unknown): Promise<T> {
  if (body === undefined) {
    return request<T>(path, { method: 'POST' });
  }
  return request<T>(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}

export function putJson<T>(path: string, body: unknown): Promise<T> {
  return request<T>(path, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}

export function patchJson<T>(path: string, body: unknown): Promise<T> {
  return request<T>(path, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}

export function deleteJson<T>(path: string): Promise<T> {
  return request<T>(path, { method: 'DELETE' });
}

export function qqAvatarUrl(uin: string, size = 100): string {
  return `https://q1.qlogo.cn/g?b=qq&nk=${encodeURIComponent(uin)}&s=${size}`;
}
