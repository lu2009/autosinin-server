import { useEffect, useMemo, useRef, useState } from 'react';
import { LayoutGrid, Plus, Search } from 'lucide-react';
import { AccountDto } from '../../api';
import { QqAvatar } from '../QqAvatar';

interface CommandPaletteProps {
  open: boolean;
  accounts: AccountDto[];
  onClose: () => void;
  onSelectGlobal: () => void;
  onSelectAccount: (uin: string) => void;
  onAddAccount: () => void;
}

export function CommandPalette({
  open,
  accounts,
  onClose,
  onSelectGlobal,
  onSelectAccount,
  onAddAccount,
}: CommandPaletteProps) {
  const [query, setQuery] = useState('');
  const inputRef = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    if (!open) return;
    setQuery('');
    const t = window.setTimeout(() => inputRef.current?.focus(), 20);
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => {
      window.clearTimeout(t);
      window.removeEventListener('keydown', onKey);
    };
  }, [open, onClose]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return accounts;
    return accounts.filter(
      (a) => a.uin.includes(q) || (a.nickname && a.nickname.toLowerCase().includes(q)),
    );
  }, [accounts, query]);

  if (!open) return null;

  return (
    <div
      className="animate-backdrop-in fixed inset-0 z-50 flex items-start justify-center bg-black/35 px-4 pt-[14vh]"
      onClick={onClose}
      role="dialog"
      aria-modal="true"
      aria-label="快速切换"
    >
      <div
        className="animate-sheet-in w-full max-w-[460px] overflow-hidden rounded-[18px] border border-[var(--line-subtle)] bg-[var(--bg-elevated)]"
        style={{ boxShadow: 'var(--shadow-sheet)' }}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center gap-2.5 border-b border-[var(--line-subtle)] px-4 py-3">
          <Search className="h-4 w-4 shrink-0 text-[var(--label-tertiary)]" />
          <input
            ref={inputRef}
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="搜索账号、QQ 号或跳转页面…"
            className="w-full border-0 bg-transparent text-[14px] text-[var(--label-primary)] outline-none placeholder:text-[var(--label-tertiary)]"
          />
          <kbd className="rounded-md bg-[var(--bg-sunken)] px-1.5 py-0.5 text-[12px] font-medium text-[var(--label-secondary)]">
            ESC
          </kbd>
        </div>

        <div className="ui-scroll max-h-[340px] overflow-y-auto p-2">
          <button
            type="button"
            onClick={() => {
              onSelectGlobal();
              onClose();
            }}
            className="flex w-full items-center gap-3 rounded-[10px] px-3 py-2 text-left text-[13px] text-[var(--label-primary)] hover:bg-[var(--bg-hover)]"
          >
            <LayoutGrid className="h-4 w-4 text-[var(--tint-blue)]" />
            <span className="flex-1 font-medium">运行概览</span>
          </button>

          <button
            type="button"
            onClick={() => {
              onAddAccount();
              onClose();
            }}
            className="flex w-full items-center gap-3 rounded-[10px] px-3 py-2 text-left text-[13px] text-[var(--label-primary)] hover:bg-[var(--bg-hover)]"
          >
            <Plus className="h-4 w-4 text-[var(--tint-blue)]" />
            <span className="flex-1 font-medium">添加 / 登录 QQ 账号</span>
          </button>

          {filtered.length > 0 && (
            <div className="mt-2 border-t border-[var(--line-subtle)] pt-2">
              <p className="px-3 pb-1 text-[12px] font-medium text-[var(--label-tertiary)]">
                托管账号
              </p>
              {filtered.map((account) => {
                const name =
                  account.nickname && account.nickname !== account.uin
                    ? account.nickname
                    : `QQ ${account.uin}`;
                return (
                  <button
                    key={account.uin}
                    type="button"
                    onClick={() => {
                      onSelectAccount(account.uin);
                      onClose();
                    }}
                    className="flex w-full items-center gap-3 rounded-[10px] px-3 py-2 text-left hover:bg-[var(--bg-hover)]"
                  >
                    <QqAvatar uin={account.uin} nickname={account.nickname} size={28} />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-[13px] font-medium text-[var(--label-primary)]">
                        {name}
                      </span>
                      <span className="block text-[12px] text-[var(--label-secondary)]">
                        QQ {account.uin} · {account.doneCount}/{account.totalCount}
                      </span>
                    </span>
                    <span
                      className="h-2 w-2 rounded-full"
                      style={{
                        backgroundColor: account.online
                          ? 'var(--tint-green)'
                          : 'var(--label-tertiary)',
                      }}
                    />
                  </button>
                );
              })}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
