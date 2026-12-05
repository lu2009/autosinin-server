import { useEffect, useState, type FormEvent } from 'react';
import { Eye, EyeOff, Server, Wifi, X } from 'lucide-react';
import {
  readApiBaseUrl,
  readApiToken,
  saveApiBaseUrl,
  saveApiToken,
} from '../api/client';
import { Button } from './ui/Button';

interface ServerConfigDialogProps {
  open: boolean;
  required?: boolean;
  onClose: () => void;
  onSaved: () => void;
}

function normalizeUrlInput(raw: string): string {
  return raw.trim().replace(/\/+$/, '');
}

export function ServerConfigDialog({
  open,
  required = false,
  onClose,
  onSaved,
}: ServerConfigDialogProps) {
  const [serverUrl, setServerUrl] = useState('');
  const [token, setToken] = useState('');
  const [showToken, setShowToken] = useState(false);
  const [testing, setTesting] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!open) return;
    setServerUrl(readApiBaseUrl());
    setToken(readApiToken());
    setError('');
    setTesting(false);
    setShowToken(false);
  }, [open]);

  useEffect(() => {
    if (!open || required) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, required, onClose]);

  if (!open) return null;

  const validateUrl = (raw: string): string | null => {
    const normalized = normalizeUrlInput(raw);
    if (!normalized) return '请输入后端服务器地址';
    if (!/^https?:\/\//i.test(normalized)) {
      return '地址需以 http:// 或 https:// 开头';
    }
    try {
      new URL(normalized);
      return null;
    } catch {
      return '服务器地址格式不正确';
    }
  };

  const commitConfig = (normalizedUrl: string, rawToken: string) => {
    saveApiBaseUrl(normalizedUrl);
    saveApiToken(rawToken);
    onSaved();
  };

  const handleTestAndSave = async (e: FormEvent) => {
    e.preventDefault();
    const validationError = validateUrl(serverUrl);
    if (validationError) {
      setError(validationError);
      return;
    }

    const normalized = normalizeUrlInput(serverUrl);
    const trimmedToken = token.trim();
    setTesting(true);
    setError('');

    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), 8000);
    try {
      const headers: Record<string, string> = {};
      if (trimmedToken) {
        headers.Authorization = `Bearer ${trimmedToken}`;
      }
      const res = await fetch(`${normalized}/health`, {
        headers,
        signal: controller.signal,
      });
      if (res.status === 401 || res.status === 403) {
        setError('鉴权失败（401/403），请检查 API Token');
        return;
      }
      if (!res.ok) {
        setError(`连接失败（HTTP ${res.status}），请确认后端服务已启动`);
        return;
      }
      const text = await res.text();
      if (/^\s*(<!doctype\s+html|<html)/i.test(text)) {
        setError('目标地址返回了网页而非 AutoSinin 后端接口，请检查端口或路径');
        return;
      }
      const authRes = await fetch(`${normalized}/api/accounts`, {
        headers,
        signal: controller.signal,
      });
      if (authRes.status === 401 || authRes.status === 403) {
        setError('鉴权失败（401/403），请检查 API Token');
        return;
      }
      if (!authRes.ok) {
        setError(`接口校验失败（HTTP ${authRes.status}），请检查后端日志`);
        return;
      }
      commitConfig(normalized, trimmedToken);
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        setError('连接超时（8 秒），请检查网络或地址是否可达');
      } else {
        setError('无法连接到服务器，请检查地址、端口或 HTTPS/CORS 配置');
      }
    } finally {
      window.clearTimeout(timer);
      setTesting(false);
    }
  };

  const handleDirectSave = () => {
    const validationError = validateUrl(serverUrl);
    if (validationError) {
      setError(validationError);
      return;
    }
    commitConfig(normalizeUrlInput(serverUrl), token.trim());
  };

  return (
    <div
      className="animate-backdrop-in fixed inset-0 z-[75] flex items-end justify-center bg-[var(--bg-scrim)] p-0 sm:items-center sm:p-4"
      onClick={required ? undefined : onClose}
      role="dialog"
      aria-modal="true"
      aria-label="连接服务器"
    >
      <div
        className="ui-glass-dialog animate-modal-in max-h-[calc(100dvh-max(24px,env(safe-area-inset-top))-12px)] w-full max-w-[420px] overflow-y-auto rounded-t-[24px] pb-[env(safe-area-inset-bottom)] sm:rounded-[20px] sm:pb-0"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex justify-center pt-2.5 pb-1 sm:hidden" aria-hidden="true">
          <span className="h-1 w-9 rounded-full bg-[var(--line-strong)]" />
        </div>

        <div className="flex items-center justify-between gap-3 border-b border-[var(--line-subtle)] px-5 py-3.5 sm:py-4">
          <div className="flex min-w-0 items-center gap-2.5">
            <span className="ui-icon-badge h-9 w-9 bg-[var(--tint-blue-soft)] text-[var(--tint-blue)]">
              <Server className="h-4 w-4" />
            </span>
            <div className="min-w-0">
              <h2 className="truncate text-[16px] font-semibold tracking-tight text-[var(--label-primary)]">
                连接服务器
              </h2>
              <p className="mt-0.5 truncate text-[12px] text-[var(--label-secondary)]">
                填写自托管 AutoSinin 后端地址与访问凭证
              </p>
            </div>
          </div>
          {!required && (
            <button
              type="button"
              onClick={onClose}
              className="grid h-8 w-8 shrink-0 place-items-center rounded-full bg-[var(--bg-sunken)] text-[var(--label-secondary)] transition-all hover:bg-[var(--bg-hover)] hover:text-[var(--label-primary)] active:scale-95"
              aria-label="关闭"
            >
              <X className="h-4 w-4" />
            </button>
          )}
        </div>

        <form onSubmit={handleTestAndSave} className="space-y-4 p-5">
          <div>
            <label
              htmlFor="autosinin-server-url"
              className="mb-1.5 block text-[12px] font-medium text-[var(--label-secondary)]"
            >
              后端地址
            </label>
            <input
              id="autosinin-server-url"
              type="url"
              inputMode="url"
              autoCapitalize="none"
              autoCorrect="off"
              spellCheck={false}
              required
              value={serverUrl}
              onChange={(e) => {
                setServerUrl(e.target.value);
                if (error) setError('');
              }}
              placeholder="https://autosinin.example.com 或 http://192.168.1.10:8080"
              className="ui-input"
            />
          </div>

          <div>
            <label
              htmlFor="autosinin-server-token"
              className="mb-1.5 block text-[12px] font-medium text-[var(--label-secondary)]"
            >
              API Token（可选）
            </label>
            <div className="relative">
              <input
                id="autosinin-server-token"
                type={showToken ? 'text' : 'password'}
                autoCapitalize="none"
                autoCorrect="off"
                spellCheck={false}
                value={token}
                onChange={(e) => {
                  setToken(e.target.value);
                  if (error) setError('');
                }}
                placeholder="服务端未启用鉴权可留空"
                className="ui-input pr-10"
              />
              <button
                type="button"
                onClick={() => setShowToken((v) => !v)}
                aria-label={showToken ? '隐藏 Token' : '显示 Token'}
                className="absolute top-1/2 right-2.5 grid h-7 w-7 -translate-y-1/2 place-items-center rounded-full text-[var(--label-tertiary)] transition-colors hover:text-[var(--label-primary)]"
              >
                {showToken ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
              </button>
            </div>
          </div>

          {error && (
            <div className="rounded-[12px] border border-[var(--tint-red)]/25 bg-[var(--tint-red-soft)] px-3.5 py-2.5 text-[12px] leading-relaxed text-[var(--tint-red-text)]">
              {error}
            </div>
          )}

          <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
            <button
              type="button"
              disabled={testing}
              onClick={handleDirectSave}
              className="text-[12px] font-medium text-[var(--label-secondary)] transition-colors hover:text-[var(--label-primary)]"
            >
              跳过测试直接保存
            </button>
            <div className="flex items-center gap-2">
              {!required && (
                <Button type="button" variant="secondary" size="sm" onClick={onClose}>
                  取消
                </Button>
              )}
              <Button
                type="submit"
                variant="primary"
                size="sm"
                loading={testing}
                icon={<Wifi className="h-3.5 w-3.5" />}
              >
                测试并连接
              </Button>
            </div>
          </div>
        </form>
      </div>
    </div>
  );
}
