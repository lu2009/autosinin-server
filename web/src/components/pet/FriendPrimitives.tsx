import { useCallback, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Search, X } from 'lucide-react';
import { api } from '../../api';
import { queryKeys } from '../../lib/queryKeys';

export function matchesFriendQuery(nick: string, uin: string, query: string): boolean {
  const q = query.trim().toLowerCase();
  if (!q) return true;
  return nick.toLowerCase().includes(q) || uin.includes(q);
}

export function usePetFriends(uin: string) {
  const [refreshing, setRefreshing] = useState(false);
  const query = useQuery({
    queryKey: queryKeys.petFriends(uin),
    queryFn: () => api.petFriends(uin),
    staleTime: 60_000,
    retry: false,
  });

  const refreshFriends = useCallback(async () => {
    setRefreshing(true);
    try {
      await api.petFriends(uin, true);
      await query.refetch();
    } finally {
      setRefreshing(false);
    }
  }, [uin, query]);

  return {
    friends: query.data ?? [],
    isLoading: query.isLoading,
    refreshing,
    refreshFriends,
  };
}

export function FriendSearchInput({
  value,
  onChange,
  placeholder = '搜昵称或 QQ 号',
  compact = false,
  className = '',
}: {
  value: string;
  onChange: (next: string) => void;
  placeholder?: string;
  compact?: boolean;
  className?: string;
}) {
  return (
    <label className={`relative block ${className}`}>
      <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--label-tertiary)]" />
      <input
        type="search"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        placeholder={placeholder}
        className={`ui-input !pl-8 !pr-8 ${compact ? '!h-8 !py-1 text-[12px]' : '!h-9 text-[13px]'}`}
      />
      {value && (
        <button
          type="button"
          onClick={() => onChange('')}
          aria-label="清空搜索"
          className="absolute right-2.5 top-1/2 -translate-y-1/2 rounded-full p-0.5 text-[var(--label-tertiary)] hover:text-[var(--label-primary)]"
        >
          <X className="h-3 w-3" />
        </button>
      )}
    </label>
  );
}
