interface CapacitorPluginListener {
  remove: () => Promise<void> | void;
}

interface CapacitorPluginsLike {
  Haptics?: {
    impact?: (options: { style: 'LIGHT' | 'MEDIUM' | 'HEAVY' }) => Promise<void>;
  };
  App?: {
    addListener?: (
      eventName: 'backButton' | 'appStateChange',
      listenerFunc: (event: { isActive?: boolean; canGoBack?: boolean }) => void,
    ) => Promise<CapacitorPluginListener> | CapacitorPluginListener;
    exitApp?: () => Promise<void> | void;
  };
}

function getCapacitorPlugins(): CapacitorPluginsLike | undefined {
  try {
    const w = window as unknown as { Capacitor?: { Plugins?: CapacitorPluginsLike } };
    return w.Capacitor?.Plugins;
  } catch {
    return undefined;
  }
}

export function hapticImpact(style: 'LIGHT' | 'MEDIUM' | 'HEAVY' = 'LIGHT'): void {
  try {
    void getCapacitorPlugins()?.Haptics?.impact?.({ style });
  } catch {
    // ignore on web or unsupported devices
  }
}

export function exitNativeApp(): void {
  try {
    void getCapacitorPlugins()?.App?.exitApp?.();
  } catch {
    // ignore
  }
}

export function listenNativeBackButton(handler: () => void): () => void {
  const appPlugin = getCapacitorPlugins()?.App;
  if (!appPlugin?.addListener) return () => {};

  let disposed = false;
  let handle: CapacitorPluginListener | null = null;

  Promise.resolve(appPlugin.addListener('backButton', () => handler()))
    .then((listener) => {
      if (disposed) {
        void listener?.remove?.();
      } else {
        handle = listener;
      }
    })
    .catch(() => {});

  return () => {
    disposed = true;
    void handle?.remove?.();
  };
}

export function listenAppActiveState(onChange: (isActive: boolean) => void): () => void {
  const onVisibility = () => {
    onChange(document.visibilityState === 'visible');
  };
  document.addEventListener('visibilitychange', onVisibility);

  const appPlugin = getCapacitorPlugins()?.App;
  let disposed = false;
  let handle: CapacitorPluginListener | null = null;

  if (appPlugin?.addListener) {
    Promise.resolve(
      appPlugin.addListener('appStateChange', (state) => {
        if (typeof state?.isActive === 'boolean') {
          onChange(state.isActive);
        }
      }),
    )
      .then((listener) => {
        if (disposed) {
          void listener?.remove?.();
        } else {
          handle = listener;
        }
      })
      .catch(() => {});
  }

  return () => {
    disposed = true;
    document.removeEventListener('visibilitychange', onVisibility);
    void handle?.remove?.();
  };
}
