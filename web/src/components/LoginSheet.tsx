import { useEffect, useRef, useState } from 'react';
import { CheckCircle2, Loader2, QrCode, ShieldCheck, Smartphone, X } from 'lucide-react';
import { api, QrLoginStateDto } from '../api';
import { Button } from './ui/Button';

declare global {
  interface Window {
    TencentCaptcha?: new (
      appIdOrEl: string,
      callback: (res: { ret: number; ticket?: string }) => void,
      options?: Record<string, unknown>,
    ) => { show: () => void };
  }
}

interface LoginSheetProps {
  open: boolean;
  initialUin?: string;
  onClose: () => void;
  onSuccess: (uin: string) => void;
}

// 底层仍是手机 QQ 9.3.85 协议，FetchQRCode 会直接返回 status=1（请求超时），被扫登录走不通
const QR_ENABLED = false;

export function LoginSheet({ open, initialUin = '', onClose, onSuccess }: LoginSheetProps) {
  const [mode, setMode] = useState<'android' | 'qr'>('android');
  const [uin, setUin] = useState(initialUin);
  const [password, setPassword] = useState('');
  const [loginState, setLoginState] = useState<QrLoginStateDto | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState('');
  const [otpDigits, setOtpDigits] = useState<string[]>(['', '', '', '', '', '']);
  const otpRefs = useRef<Array<HTMLInputElement | null>>([]);
  const captchaTriggeredRef = useRef<string>('');

  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  useEffect(() => {
    if (open) {
      setUin(initialUin);
      setPassword('');
      setLoginState(null);
      setError('');
      setOtpDigits(['', '', '', '', '', '']);
      captchaTriggeredRef.current = '';
    }
  }, [open, initialUin]);

  // Poll active login / QR state
  useEffect(() => {
    if (!open || !loginState?.qrId) return;
    if (loginState.status === 'LOGGED_IN') {
      const timer = setTimeout(() => {
        onSuccess(loginState.uin || uin);
        onClose();
      }, 650);
      return () => clearTimeout(timer);
    }
    if (loginState.status === 'ERROR') return;

    const interval = setInterval(async () => {
      try {
        const next = await api.pollLoginState(loginState.qrId);
        setLoginState(next);
      } catch {
        // ignore transient poll error
      }
    }, 1500);
    return () => clearInterval(interval);
  }, [open, loginState?.qrId, loginState?.status, loginState?.uin, uin, onSuccess, onClose]);

  // Auto-open TencentCaptcha when backend requests NEED_CAPTCHA
  useEffect(() => {
    if (!loginState || loginState.status !== 'NEED_CAPTCHA' || !loginState.url) return;
    if (captchaTriggeredRef.current === loginState.qrId) return;
    captchaTriggeredRef.current = loginState.qrId;

    const match = loginState.url.match(/[?&]aid=(\d+)/);
    const aid = match?.[1] || '16';
    // sid/uin 把滑块票据绑定到本次登录挑战，缺了腾讯会判无效（WtLogin 237）
    let sid = '';
    let uinParam = '0';
    try {
      const u = new URL(loginState.url);
      sid = u.searchParams.get('sid') || '';
      uinParam = u.searchParams.get('uin') || '0';
    } catch {
      // URL 解析失败时使用默认值
    }
    if (window.TencentCaptcha) {
      try {
        const cap = new window.TencentCaptcha(aid, async (res) => {
          if (res.ret === 0 && res.ticket) {
            try {
              await api.submitAndroidVerify(loginState.qrId, res.ticket);
              const next = await api.pollLoginState(loginState.qrId);
              setLoginState(next);
            } catch (e) {
              setError(e instanceof Error ? e.message : '提交滑块票据失败');
            }
          }
        }, { sid, uin: uinParam });
        cap.show();
      } catch {
        // user can still click link manually
      }
    }
  }, [loginState]);

  if (!open) return null;

  const handleAndroidLogin = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!uin.trim() || !password) return;
    setSubmitting(true);
    setError('');
    captchaTriggeredRef.current = '';
    try {
      const res = await api.startAndroidLogin(uin.trim(), password);
      setLoginState(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : '发起登录失败');
    } finally {
      setSubmitting(false);
    }
  };

  const handleStartQr = async () => {
    setSubmitting(true);
    setError('');
    try {
      const res = await api.startQrLogin();
      setLoginState(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : '获取二维码失败');
    } finally {
      setSubmitting(false);
    }
  };

  const handleOtpChange = (index: number, val: string) => {
    const clean = val.replace(/\D/g, '');
    if (clean.length > 1) {
      const next = [...otpDigits];
      for (let i = 0; i < 6; i++) {
        next[i] = clean[i] ?? '';
      }
      setOtpDigits(next);
      const focusIdx = Math.min(5, clean.length);
      otpRefs.current[focusIdx]?.focus();
      return;
    }
    const next = [...otpDigits];
    next[index] = clean;
    setOtpDigits(next);
    if (clean && index < 5) {
      otpRefs.current[index + 1]?.focus();
    }
  };

  const handleOtpSubmit = async () => {
    if (!loginState?.qrId) return;
    const code = otpDigits.join('');
    if (code.length < 4) return;
    setSubmitting(true);
    setError('');
    try {
      await api.submitAndroidVerify(loginState.qrId, code);
      const next = await api.pollLoginState(loginState.qrId);
      setLoginState(next);
    } catch (err) {
      setError(err instanceof Error ? err.message : '短信验证提交失败');
    } finally {
      setSubmitting(false);
    }
  };

  const loginStep =
    loginState?.status === 'LOGGED_IN'
      ? 3
      : loginState && ['LOGGING_IN', 'NEED_CAPTCHA', 'NEED_SMS'].includes(loginState.status)
        ? 2
        : 1;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4" role="dialog" aria-modal="true">
      <div className="fixed inset-0 bg-black/40 backdrop-blur-[2px]" onClick={onClose} />
      <div
        className="aev-card aev-sheet relative z-10 w-full max-w-[430px] overflow-hidden p-6"
        style={{ backgroundColor: 'var(--aev-surface)', boxShadow: 'var(--aev-shadow-lg)' }}
      >
        {/* Header */}
        <div className="mb-4 flex items-center justify-between">
          <div>
            <h2 className="text-[18px] font-semibold tracking-tight text-[var(--aev-ink)]">添加或登录 QQ 账号</h2>
            <p className="text-[12px] text-[var(--aev-muted)]">
              Android Pad 协议支持不挤掉手机端 QQ
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="cursor-pointer rounded-full bg-[var(--aev-sunken)] p-1.5 text-[var(--aev-muted)] transition-colors hover:text-[var(--aev-ink)]"
            aria-label="关闭"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* 3-Step Indicator */}
        <div className="mb-4 grid grid-cols-3 gap-2">
          {[
            { step: 1, label: '1. 输入凭证' },
            { step: 2, label: '2. 安全验证' },
            { step: 3, label: '3. 完成上线' },
          ].map((item) => {
            const active = loginStep === item.step;
            const done = loginStep > item.step;
            return (
              <div
                key={item.step}
                className="rounded-xl border px-2.5 py-1.5 text-center text-[11px] font-semibold transition-colors"
                style={{
                  borderColor: active ? 'var(--aev-accent)' : 'var(--aev-line)',
                  backgroundColor: done
                    ? 'var(--aev-success-soft)'
                    : active
                      ? 'var(--aev-accent-soft)'
                      : 'var(--aev-sunken)',
                  color: done
                    ? 'var(--aev-success)'
                    : active
                      ? 'var(--aev-accent)'
                      : 'var(--aev-faint)',
                }}
              >
                {item.label}
              </div>
            );
          })}
        </div>

        {/* Segmented Control */}
        <div className="aev-seg mb-5 grid w-full grid-cols-2">
          <button
            type="button"
            data-active={mode === 'android' ? 'true' : 'false'}
            onClick={() => {
              setMode('android');
              setLoginState(null);
              setError('');
            }}
            className="flex items-center justify-center gap-1.5"
          >
            <Smartphone className="h-3.5 w-3.5" />
            Android Pad 登录
          </button>
          <button
            type="button"
            disabled={!QR_ENABLED}
            data-active={mode === 'qr' ? 'true' : 'false'}
            title={QR_ENABLED ? undefined : '移动端协议不支持被扫，请改用 QQ 号码 + 密码登录'}
            onClick={() => {
              if (!QR_ENABLED) return;
              setMode('qr');
              setLoginState(null);
              setError('');
            }}
            className="flex items-center justify-center gap-1.5"
          >
            <QrCode className="h-3.5 w-3.5" />
            扫码登录
          </button>
        </div>

        {!QR_ENABLED && (
          <p className="-mt-3 mb-4 text-[11px] leading-relaxed text-[var(--aev-muted)]">
            扫码登录暂不可用：手机 QQ 协议已不接受被扫，请使用左侧密码登录。
          </p>
        )}

        {/* Android Login Form */}
        {mode === 'android' && (
          <form onSubmit={handleAndroidLogin} className="space-y-3.5">
            <div>
              <label className="mb-1 block text-[12px] font-medium text-[var(--aev-muted)]">
                QQ 号码
              </label>
              <input
                type="text"
                inputMode="numeric"
                value={uin}
                onChange={(e) => setUin(e.target.value)}
                placeholder="例如 3885997084"
                className="aev-input !py-2.5 !text-[14px]"
              />
            </div>
            <div>
              <label className="mb-1 block text-[12px] font-medium text-[var(--aev-muted)]">
                密码
              </label>
              <input
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="输入 QQ 密码"
                className="aev-input !py-2.5 !text-[14px]"
              />
            </div>

            <Button
              type="submit"
              variant="primary"
              size="md"
              loading={submitting}
              disabled={!uin.trim() || !password}
              className="w-full !rounded-xl !py-2.5 !text-[14px]"
            >
              发起登录
            </Button>
          </form>
        )}

        {/* QR Login */}
        {QR_ENABLED && mode === 'qr' && (
          <div className="flex flex-col items-center py-2 text-center">
            {!loginState?.pngBase64 ? (
              <Button
                type="button"
                variant="primary"
                size="md"
                loading={submitting}
                onClick={handleStartQr}
                className="!rounded-xl"
              >
                生成登录二维码
              </Button>
            ) : (
              <div className="space-y-3">
                <img
                  src={`data:image/png;base64,${loginState.pngBase64}`}
                  alt="QQ 登录二维码"
                  className="mx-auto h-44 w-44 rounded-2xl border border-[var(--aev-line)] bg-white p-2"
                />
                <div className="text-[13px] text-[var(--aev-muted)]">
                  请使用手机 QQ 扫描二维码确认
                </div>
              </div>
            )}
          </div>
        )}

        {/* Verification States */}
        {loginState && loginState.status === 'LOGGING_IN' && (
          <div className="mt-4 flex items-center gap-2 rounded-xl border border-[var(--aev-line)] bg-[var(--aev-sunken)] px-3.5 py-2.5 text-[13px] text-[var(--aev-ink)]">
            <Loader2 className="h-4 w-4 animate-spin text-[var(--aev-accent)]" />
            正在连接腾讯验证服务器...
          </div>
        )}

        {loginState && loginState.status === 'NEED_CAPTCHA' && (
          <div className="mt-4 space-y-2 rounded-xl border border-[var(--aev-line)] bg-[var(--aev-sunken)] px-3.5 py-3 text-[13px]">
            <div className="flex items-center gap-2 font-semibold text-[var(--aev-ink)]">
              <ShieldCheck className="h-4 w-4 text-[var(--aev-warning)]" />
              需要完成安全滑块验证
            </div>
            <p className="text-[12px] text-[var(--aev-muted)]">
              已尝试自动唤起验证弹窗；如未弹出，请点击下方链接或手动提交 ticket。
            </p>
            {loginState.url && (
              <a
                href={loginState.url}
                target="_blank"
                rel="noreferrer"
                className="inline-block text-[12px] font-semibold text-[var(--aev-accent)] underline"
              >
                打开安全验证页面
              </a>
            )}
          </div>
        )}

        {loginState && loginState.status === 'NEED_SMS' && (
          <div className="mt-4 space-y-3 rounded-xl border border-[var(--aev-line)] bg-[var(--aev-sunken)] px-3.5 py-3">
            <div className="text-[13px] font-semibold text-[var(--aev-ink)]">
              请输入短信验证码
              {loginState.url && (
                <span className="ml-1.5 text-[12px] font-normal text-[var(--aev-muted)]">
                  ({loginState.url})
                </span>
              )}
            </div>
            <div className="grid grid-cols-6 gap-2">
              {otpDigits.map((digit, idx) => (
                <input
                  key={idx}
                  ref={(el) => {
                    otpRefs.current[idx] = el;
                  }}
                  type="text"
                  inputMode="numeric"
                  maxLength={6}
                  value={digit}
                  onChange={(e) => handleOtpChange(idx, e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === 'Backspace' && !digit && idx > 0) {
                      otpRefs.current[idx - 1]?.focus();
                    }
                  }}
                  className="tabular-nums h-11 rounded-xl border border-[var(--aev-line)] bg-[var(--aev-surface)] text-center text-[17px] font-semibold text-[var(--aev-ink)] outline-none focus:border-[var(--aev-accent)]"
                />
              ))}
            </div>
            <Button
              type="button"
              variant="primary"
              size="md"
              onClick={handleOtpSubmit}
              disabled={submitting || otpDigits.join('').length < 4}
              className="w-full !rounded-xl"
            >
              提交短信验证码
            </Button>
          </div>
        )}

        {loginState && loginState.status === 'LOGGED_IN' && (
          <div
            className="mt-4 flex items-center gap-2 rounded-xl px-3.5 py-2.5 text-[13px] font-semibold"
            style={{ backgroundColor: 'var(--aev-success-soft)', color: 'var(--aev-success)' }}
          >
            <CheckCircle2 className="h-4 w-4" />
            登录成功，正在刷新控制台...
          </div>
        )}

        {(error || loginState?.status === 'ERROR') && (
          <div
            className="mt-4 rounded-xl px-3.5 py-2.5 text-[12px] font-medium"
            style={{ backgroundColor: 'var(--aev-danger-soft)', color: 'var(--aev-danger)' }}
          >
            {error || loginState?.error}
          </div>
        )}
      </div>
    </div>
  );
}
