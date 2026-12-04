import { createContext, useCallback, useContext, useState, type ReactNode } from 'react';
import { ToastContainer, type ToastItem, type ToastTone } from '../components/ui/ToastContainer';

type ShowToastFn = (message: string, tone?: ToastTone) => void;

const ToastContext = createContext<ShowToastFn>(() => {});

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<ToastItem[]>([]);

  const showToast = useCallback<ShowToastFn>((message, tone = 'info') => {
    const id = Date.now() + Math.floor(Math.random() * 1000);
    setToasts((prev) => [...prev.slice(-3), { id, message, tone }]);
    window.setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id));
    }, 3400);
  }, []);

  const dismissToast = useCallback((id: number) => {
    setToasts((prev) => prev.filter((t) => t.id !== id));
  }, []);

  return (
    <ToastContext.Provider value={showToast}>
      {children}
      <ToastContainer items={toasts} onDismiss={dismissToast} />
    </ToastContext.Provider>
  );
}

export function useToast(): ShowToastFn {
  return useContext(ToastContext);
}
