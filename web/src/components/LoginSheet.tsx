import { useEffect, useRef, useState } from 'react';
import { CheckCircle2, Loader2, ShieldCheck } from 'lucide-react';
import { api, QrLoginStateDto } from '../api';
import { QqAvatar } from './QqAvatar';
import { Button } from './ui/Button';
import { Sheet } from './ui/Sheet';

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

export function LoginSheet({ open, initialUin = '', onClose, onSuccess }: LoginSheetProps) {
  const [uin, setUin] = useState(initialUin);
  const [password, setPassword] = useState('');
  const [loginState, setLoginState] = useState<QrLoginStateDto | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState('');
  const [otpDigits, setOtpDigits] = useState<string[]>(['', '', '', '', '', '']);
  const otpRefs = useRef<Array<HTMLInputElement | null>>([]);
  const captchaTriggeredRef = useRef<string>('');

  const isRelogin = Boolean(initialUin);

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

  useEffect(() => {
    if (!loginState || loginState.status !== 'NEED_CAPTCHA' || !loginState.url) return;
    if (captchaTriggeredRef.current === loginState.qrId) return;
    captchaTriggeredRef.current = loginState.qrId;

    const match = loginState.url.match(/[?&]aid=(\d+)/);
    const aid = match?.[1] || '16';
    let sid = '';
    let uinParam = '0';
    try {
      const u = new URL(loginState.url);
      sid = u.searchParams.get('sid') || '';
      uinParam = u.searchParams.get('uin') || '0';
    } catch {
      // use fallback
    }
    if (window.TencentCaptcha) {
      try {
        const cap = new window.TencentCaptcha(
          aid,
          async (res) => {
            if (res.ret === 0 && res.ticket) {
              try {
                await api.submitAndroidVerify(loginState.qrId, res.ticket);
                const next = await api.pollLoginState(loginState.qrId);
                setLoginState(next);
              } catch (e) {
                setError(e instanceof Error ? e.message : '提交滑块票据失败');
              }
            }
          },
          { sid, uin: uinParam },
        );
        cap.show();
      } catch {
        // user can click link manually
      }
    }
  }, [loginState]);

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

  const handleOtpChange = (index: number, val: string) => {
    const clean = val.replace(/\D/g, '');
    if (clean.length > 1) {
      const next = [...otpDigits];
      for (let i = 0; i < 6; i++) next[i] = clean[i] ?? '';
      setOtpDigits(next);
      otpRefs.current[Math.min(5, clean.length)]?.focus();
      return;
    }
    const next = [...otpDigits];
    next[index] = clean;
    setOtpDigits(next);
    if (clean && index < 5) otpRefs.current[index + 1]?.focus();
  };

  const submitVerifyValue = async (value: string) => {
    if (!loginState?.qrId) return;
    setSubmitting(true);
    setError('');
    try {
      await api.submitAndroidVerify(loginState.qrId, value);
      const next = await api.pollLoginState(loginState.qrId);
      setLoginState(next);
    } catch (err) {
      setError(err instanceof Error ? err.message : '验证提交失败');
    } finally {
      setSubmitting(false);
    }
  };

  const handleOtpSubmit = async () => {
    const code = otpDigits.join('');
    if (code.length < 4) return;
    await submitVerifyValue(code);
  };

  return (
    <Sheet
      open={open}
      variant="modal"
      title={isRelogin ? '重新登录账号' : '添加 QQ 账号'}
      subtitle="使用 Android Pad 协议登录，不会挤掉手机端 QQ"
      onClose={onClose}
    >
      <div className="space-y-4 p-5">
        {isRelogin && (
          <div className="flex items-center gap-3 rounded-[12px] bg-[var(--bg-sunken)] px-3.5 py-2.5">
            <QqAvatar uin={initialUin} nickname={initialUin} size={34} />
            <div>
              <p className="text-[13px] font-semibold text-[var(--label-primary)]">
                QQ {initialUin}
              </p>
              <p className="text-[12px] text-[var(--label-secondary)]">
                请输入密码以更新本地登录凭证
              </p>
            </div>
          </div>
        )}

        <form onSubmit={handleAndroidLogin} className="space-y-3.5">
          {!isRelogin && (
            <label className="block text-[12px] font-medium text-[var(--label-secondary)]">
              QQ 号码
              <input
                type="text"
                inputMode="numeric"
                value={uin}
                onChange={(e) => setUin(e.target.value)}
                placeholder="例如 3885997084"
                className="aev-input mt-1.5 !py-2.5 !text-[14px]"
              />
            </label>
          )}

          <label className="block text-[12px] font-medium text-[var(--label-secondary)]">
            QQ 密码
            <input
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="输入登录密码"
              autoFocus={isRelogin}
              className="aev-input mt-1.5 !py-2.5 !text-[14px]"
            />
          </label>

          <Button
            type="submit"
            variant="primary"
            size="md"
            loading={submitting}
            disabled={!uin.trim() || !password}
            className="w-full !h-[40px] !text-[14px]"
          >
            {isRelogin ? '重新登录' : '登录账号'}
          </Button>
        </form>

        {loginState?.status === 'LOGGING_IN' && (
          <div className="flex items-center gap-2 rounded-[12px] bg-[var(--bg-sunken)] px-3.5 py-2.5 text-[13px] text-[var(--label-primary)]">
            <Loader2 className="h-4 w-4 animate-spin text-[var(--tint-blue)]" />
            正在连接验证服务器…
          </div>
        )}

        {loginState?.status === 'NEED_CAPTCHA' && (
          <div className="space-y-2 rounded-[12px] bg-[var(--tint-orange-soft)] px-3.5 py-3 text-[13px]">
            <div className="flex items-center gap-2 font-semibold text-[var(--label-primary)]">
              <ShieldCheck className="h-4 w-4 text-[var(--tint-orange-text)]" />
              需要完成安全滑块验证
            </div>
            <p className="text-[12px] text-[var(--label-secondary)]">
              已尝试自动唤起滑块窗口；如未弹出，请点击下方链接完成验证。
            </p>
            {loginState.url && (
              <a
                href={loginState.url}
                target="_blank"
                rel="noreferrer"
                className="inline-block text-[12px] font-semibold text-[var(--tint-blue)] underline"
              >
                打开安全验证页面
              </a>
            )}
          </div>
        )}

        {loginState?.status === 'NEED_SMS' && (() => {
          const isWebVerifyUrl = /^https?:\/\//i.test(loginState.url ?? '');
          return (
            <div className="space-y-3 rounded-[12px] bg-[var(--bg-sunken)] px-3.5 py-3">
              {isWebVerifyUrl ? (
                <div className="space-y-2">
                  <div className="text-[13px] font-semibold text-[var(--label-primary)]">
                    需要完成网页安全验证
                  </div>
                  <p className="text-[12px] text-[var(--label-secondary)]">
                    QQ 未直接下发短信，请先打开下方安全验证页面完成扫码或短信验证，完成后再点击「已完成验证，继续登录」。
                  </p>
                  <div className="flex flex-wrap items-center gap-3">
                    <a
                      href={loginState.url}
                      target="_blank"
                      rel="noreferrer"
                      className="inline-block text-[12px] font-semibold text-[var(--tint-blue)] underline"
                    >
                      打开安全验证页面
                    </a>
                    <Button
                      type="button"
                      variant="primary"
                      size="sm"
                      onClick={() => submitVerifyValue('')}
                      disabled={submitting}
                    >
                      已完成验证，继续登录
                    </Button>
                  </div>
                </div>
              ) : (
                <div className="text-[13px] font-semibold text-[var(--label-primary)]">
                  请输入短信验证码
                  {loginState.url && (
                    <span className="ml-1.5 text-[12px] font-normal text-[var(--label-secondary)]">
                      ({loginState.url})
                    </span>
                  )}
                </div>
              )}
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
                    className="tabular-nums h-11 rounded-[10px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] text-center text-[17px] font-semibold text-[var(--label-primary)] outline-none focus:border-[var(--tint-blue)]"
                  />
                ))}
              </div>
              <Button
                type="button"
                variant={isWebVerifyUrl ? 'secondary' : 'primary'}
                size="md"
                onClick={handleOtpSubmit}
                disabled={submitting || otpDigits.join('').length < 4}
                className="w-full"
              >
                提交验证码
              </Button>
            </div>
          );
        })()}

        {loginState?.status === 'LOGGED_IN' && (
          <div className="flex items-center gap-2 rounded-[12px] bg-[var(--tint-green-soft)] px-3.5 py-2.5 text-[13px] font-semibold text-[var(--tint-green-text)]">
            <CheckCircle2 className="h-4 w-4" />
            登录成功，正在刷新控制台…
          </div>
        )}

        {(error || loginState?.status === 'ERROR') && (
          <div className="rounded-[12px] bg-[var(--tint-red-soft)] px-3.5 py-2.5 text-[12px] font-medium text-[var(--tint-red-text)]">
            {error || loginState?.error}
          </div>
        )}
      </div>
    </Sheet>
  );
}
