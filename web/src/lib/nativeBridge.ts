interface CapacitorPluginListener {
  remove: () => Promise<void> | void;
}

interface LocalNotificationChannel {
  id: string;
  name: string;
  description?: string;
  importance?: number;
  visibility?: number;
  vibration?: boolean;
}

interface LocalNotificationItem {
  id: number;
  title: string;
  body: string;
  channelId?: string;
  schedule?: { at: Date };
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
  LocalNotifications?: {
    checkPermissions?: () => Promise<{ display?: string }>;
    requestPermissions?: () => Promise<{ display?: string }>;
    createChannel?: (channel: LocalNotificationChannel) => Promise<void>;
    schedule?: (options: { notifications: LocalNotificationItem[] }) => Promise<unknown>;
  };
}

export type NotificationPermissionState = 'granted' | 'denied' | 'prompt' | 'unsupported';

const ANDROID_ALERT_CHANNEL_ID = 'autosinin-alerts';
let channelInitialized = false;
let localNotificationSeq = 1;

function getCapacitorPlugins(): CapacitorPluginsLike | undefined {
  try {
    const w = window as unknown as { Capacitor?: { Plugins?: CapacitorPluginsLike } };
    return w.Capacitor?.Plugins;
  } catch {
    return undefined;
  }
}

export function hasNativeLocalNotifications(): boolean {
  return Boolean(getCapacitorPlugins()?.LocalNotifications?.schedule);
}

async function ensureAndroidNotificationChannel(): Promise<void> {
  if (channelInitialized) return;
  const plugin = getCapacitorPlugins()?.LocalNotifications;
  if (!plugin?.createChannel) {
    channelInitialized = true;
    return;
  }
  try {
    await plugin.createChannel({
      id: ANDROID_ALERT_CHANNEL_ID,
      name: 'AutoSinin 告警提醒',
      description: '账号掉线、风控验证与宠物托管异常提醒',
      importance: 4,
      visibility: 1,
      vibration: true,
    });
  } catch {
    // iOS or older runtimes ignore createChannel
  } finally {
    channelInitialized = true;
  }
}

export async function checkNotificationPermission(): Promise<NotificationPermissionState> {
  const nativePlugin = getCapacitorPlugins()?.LocalNotifications;
  if (nativePlugin?.checkPermissions) {
    try {
      const res = await nativePlugin.checkPermissions();
      const display = res?.display;
      if (display === 'granted') return 'granted';
      if (display === 'denied') return 'denied';
      return 'prompt';
    } catch {
      return 'unsupported';
    }
  }
  if (typeof Notification === 'undefined') return 'unsupported';
  try {
    if (Notification.permission === 'granted') return 'granted';
    if (Notification.permission === 'denied') return 'denied';
    return 'prompt';
  } catch {
    return 'unsupported';
  }
}

export async function requestNotificationPermission(): Promise<boolean> {
  const nativePlugin = getCapacitorPlugins()?.LocalNotifications;
  if (nativePlugin?.requestPermissions) {
    try {
      const res = await nativePlugin.requestPermissions();
      const granted = res?.display === 'granted';
      if (granted) {
        await ensureAndroidNotificationChannel();
      }
      return granted;
    } catch {
      return false;
    }
  }
  if (typeof Notification === 'undefined') return false;
  try {
    const res = await Notification.requestPermission();
    return res === 'granted';
  } catch {
    return false;
  }
}

export async function sendLocalNotificationDetailed(
  title: string,
  body: string,
): Promise<{ ok: boolean; reason: string }> {
  const nativePlugin = getCapacitorPlugins()?.LocalNotifications;
  if (nativePlugin?.schedule) {
    try {
      const status = await checkNotificationPermission();
      if (status !== 'granted') {
        return { ok: false, reason: '未授予系统通知权限，请在手机应用设置中开启通知' };
      }
      await ensureAndroidNotificationChannel();
      const id = ((Math.floor(Date.now() / 1000) % 1_000_000) * 1000) + (localNotificationSeq++ % 1000);
      await nativePlugin.schedule({
        notifications: [
          {
            id,
            title,
            body,
            channelId: ANDROID_ALERT_CHANNEL_ID,
            schedule: { at: new Date(Date.now() + 250) },
          },
        ],
      });
      return { ok: true, reason: '已发送本地测试通知（如未弹出横幅，请检查手机悬浮通知权限）' };
    } catch (err) {
      return {
        ok: false,
        reason: err instanceof Error ? `原生通知发送失败：${err.message}` : '原生通知发送失败',
      };
    }
  }

  if (typeof Notification === 'undefined') {
    return { ok: false, reason: '当前环境未加载本地通知插件，请重新打包安装 APK' };
  }
  try {
    if (Notification.permission !== 'granted') {
      return { ok: false, reason: '浏览器未授予通知权限' };
    }
    new Notification(title, { body });
    return { ok: true, reason: '已发送浏览器测试通知' };
  } catch (err) {
    return {
      ok: false,
      reason: err instanceof Error ? `浏览器通知失败：${err.message}` : '浏览器通知失败',
    };
  }
}

export async function sendLocalNotification(title: string, body: string): Promise<boolean> {
  const res = await sendLocalNotificationDetailed(title, body);
  return res.ok;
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
