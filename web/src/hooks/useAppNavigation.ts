import { useEffect, useState } from 'react';
import type { AccountDto } from '../api';

export type AccountTabKey = 'tasks' | 'pet' | 'activity';
export type AppTabKey = 'overview' | AccountTabKey;

const NAV_STORAGE_KEY = 'autosinin-nav-v1';

interface PersistedNav {
  tab: AppTabKey;
  uin: string | null;
}

function isAppTabKey(value: string | null | undefined): value is AppTabKey {
  return value === 'overview' || value === 'tasks' || value === 'pet' || value === 'activity';
}

function readPersistedNav(): PersistedNav | null {
  try {
    const raw = window.localStorage.getItem(NAV_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as { tab?: string; uin?: string | null };
    return {
      tab: isAppTabKey(parsed.tab) ? parsed.tab : 'overview',
      uin: typeof parsed.uin === 'string' && parsed.uin ? parsed.uin : null,
    };
  } catch {
    return null;
  }
}

function readInitialNav(): PersistedNav {
  const params = new URLSearchParams(window.location.search);
  const rawTab = params.get('tab');
  const rawView = params.get('view');
  const urlUin = params.get('uin');

  // URL deep-link takes precedence when explicitly present
  if (rawTab || rawView || urlUin) {
    let tab: AppTabKey = 'overview';
    if (isAppTabKey(rawTab)) {
      tab = rawTab;
    } else if (rawView === 'account' || urlUin) {
      tab = 'tasks';
    }
    return { tab, uin: urlUin || null };
  }

  return readPersistedNav() ?? { tab: 'overview', uin: null };
}

export function useAppNavigation(accounts: AccountDto[]) {
  const [initial] = useState(readInitialNav);
  const [activeTab, setActiveTab] = useState<AppTabKey>(initial.tab);
  const [selectedUin, setSelectedUin] = useState<string | null>(initial.uin);
  // Keep selectedUin valid when accounts load or change
  useEffect(() => {
    if (!selectedUin && accounts.length > 0) {
      setSelectedUin(accounts[0].uin);
    } else if (selectedUin && accounts.length > 0 && !accounts.some((a) => a.uin === selectedUin)) {
      setSelectedUin(accounts[0].uin);
    }
  }, [accounts, selectedUin]);

  const activeAccount = accounts.find((a) => a.uin === selectedUin) ?? accounts[0] ?? null;

  // Persist last active tab & account for native-like restore on reopen
  useEffect(() => {
    try {
      window.localStorage.setItem(
        NAV_STORAGE_KEY,
        JSON.stringify({ tab: activeTab, uin: activeAccount?.uin ?? selectedUin }),
      );
    } catch {
      // ignore storage quota / private mode errors
    }
  }, [activeTab, activeAccount?.uin, selectedUin]);

  // Keep URL query string synchronized for deep-linking & browser reload
  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    params.delete('view');
    params.set('tab', activeTab);
    if (activeTab === 'overview') {
      params.delete('uin');
    } else if (activeAccount?.uin) {
      params.set('uin', activeAccount.uin);
    }
    try {
      const qs = params.toString();
      const nextUrl = qs ? `${window.location.pathname}?${qs}` : window.location.pathname;
      window.history.replaceState(null, '', nextUrl);
    } catch {
      // ignore history errors in restricted WebView / file: protocol
    }
  }, [activeTab, activeAccount?.uin]);

  return {
    activeTab,
    setActiveTab,
    selectedUin,
    setSelectedUin,
    activeAccount,
  };
}
