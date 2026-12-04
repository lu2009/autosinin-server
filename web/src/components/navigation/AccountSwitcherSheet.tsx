import { useMemo, useState } from 'react';
import { Check, Plus, Search } from 'lucide-react';
import type { AccountDto } from '../../api';
import { QqAvatar } from '../QqAvatar';
import { Button } from '../ui/Button';
import { Sheet } from '../ui/Sheet';

interface AccountSwitcherSheetProps {
  open: boolean;
  accounts: AccountDto[];
  selectedUin: string | null;
  onClose: () => void;
  onSelect: (uin: string) => void;
  onAddAccount: () => void;
}

export function AccountSwitcherSheet({
  open,
  accounts,
  selectedUin,
  onClose,
  onSelect,
  onAddAccount,
}: AccountSwitcherSheetProps) {
  const [search, setSearch] = useState('');

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return accounts;
    return accounts.filter(
      (a) => a.uin.includes(q) || (a.nickname && a.nickname.toLowerCase().includes(q)),
    );
  }, [accounts, search]);

  return (
    <Sheet
      open={open}
      variant="modal"
      title="切换账号"
      subtitle={`共 ${accounts.length} 个托管账号`}
      onClose={onClose}
    >
      <div className="flex min-h-0 flex-1 flex-col">
        {accounts.length > 4 && (
          <div className="border-b border-[var(--line-subtle)] px-4 py-3">
            <label className="flex h-10 items-center gap-2 rounded-[11px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] px-3 text-[var(--label-tertiary)]">
              <Search className="h-4 w-4 shrink-0" />
              <input
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="搜索昵称或 QQ 号…"
                className="w-full border-0 bg-transparent text-[13px] text-[var(--label-primary)] outline-none placeholder:text-[var(--label-tertiary)]"
              />
            </label>
          </div>
        )}

        <div className="ui-scroll max-h-[56vh] overflow-y-auto p-3">
          {filtered.length === 0 ? (
            <p className="px-4 py-8 text-center text-[13px] text-[var(--label-tertiary)]">
              没有匹配的账号
            </p>
          ) : (
            <div className="space-y-1.5">
              {filtered.map((account) => {
                const active = account.uin === selectedUin;
                const name =
                  account.nickname && account.nickname !== account.uin
                    ? account.nickname
                    : `QQ ${account.uin}`;
                const statusColor = account.verifyReason
                  ? 'var(--tint-orange)'
                  : account.online
                    ? 'var(--tint-green)'
                    : 'var(--label-tertiary)';

                return (
                  <button
                    key={account.uin}
                    type="button"
                    onClick={() => {
                      onSelect(account.uin);
                      onClose();
                    }}
                    className={`flex min-h-[56px] w-full items-center gap-3 rounded-[14px] px-3 py-2.5 text-left transition-colors ${
                      active
                        ? 'border border-[var(--tint-blue)]/30 bg-[var(--tint-blue-soft)]'
                        : 'border border-transparent hover:bg-[var(--bg-hover)]'
                    }`}
                  >
                    <div className="relative shrink-0">
                      <QqAvatar uin={account.uin} nickname={account.nickname} size={40} />
                      <span
                        className="absolute -right-0.5 -bottom-0.5 h-2.5 w-2.5 rounded-full ring-2 ring-[var(--bg-elevated)]"
                        style={{ backgroundColor: statusColor }}
                      />
                    </div>
                    <div className="min-w-0 flex-1">
                      <div className="flex items-center gap-2">
                        <span className="truncate text-[14px] font-semibold text-[var(--label-primary)]">
                          {name}
                        </span>
                        {account.verifyReason && (
                          <span className="shrink-0 rounded-full bg-[var(--tint-orange-soft)] px-2 py-0.5 text-[12px] font-medium text-[var(--tint-orange-text)]">
                            需登录
                          </span>
                        )}
                      </div>
                      <p className="tabular-nums mt-0.5 text-[12px] text-[var(--label-secondary)]">
                        QQ {account.uin} · 今日 {account.doneCount}/{account.totalCount}
                      </p>
                    </div>
                    {active && <Check className="h-4 w-4 shrink-0 text-[var(--tint-blue)]" />}
                  </button>
                );
              })}
            </div>
          )}
        </div>

        <div className="border-t border-[var(--line-subtle)] p-4">
          <Button
            variant="primary"
            size="md"
            icon={<Plus className="h-4 w-4" />}
            onClick={() => {
              onClose();
              onAddAccount();
            }}
            className="w-full"
          >
            添加 / 登录 QQ 账号
          </Button>
        </div>
      </div>
    </Sheet>
  );
}
