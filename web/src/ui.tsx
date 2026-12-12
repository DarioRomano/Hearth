import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { errorMessage } from './lib/pb';

/** Shows a message; with undo, the message offers to take the action back for a few seconds. */
type Toast = (message: string, undo?: () => unknown) => void;
const ToastContext = createContext<Toast>(() => {});

/** A short message at the bottom of the screen, e.g. after an action or on failure. */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [shown, setShown] = useState<{ message: string; undo?: () => unknown } | null>(null);
  const timer = useRef<number>(undefined);
  const show = useCallback((message: string, undo?: () => unknown) => {
    setShown({ message, undo });
    window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => setShown(null), undo ? 7000 : 4000);
  }, []);
  return (
    <ToastContext.Provider value={show}>
      {children}
      {shown && (
        <div className="toast" role="status">
          {shown.message}
          {shown.undo && (
            <button className="toast-undo" onClick={() => {
              const undo = shown.undo!;
              setShown(null);
              Promise.resolve(undo()).catch((e) => show(errorMessage(e)));
            }}>Undo</button>
          )}
        </div>
      )}
    </ToastContext.Provider>
  );
}

export const useToast = () => useContext(ToastContext);

/** Runs an action, showing any failure as a toast. */
export function useAction() {
  const toast = useToast();
  return useCallback(
    async (fn: () => Promise<unknown>, success?: string) => {
      try {
        await fn();
        if (success) toast(success);
        return true;
      } catch (e) {
        toast(errorMessage(e));
        return false;
      }
    },
    [toast],
  );
}

export function Dialog({ open, onClose, children }: { open: boolean; onClose: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const d = ref.current;
    if (!d) return;
    if (open && !d.open) d.showModal();
    if (!open && d.open) d.close();
  }, [open]);
  return <dialog ref={ref} onClose={onClose}>{open && children}</dialog>;
}

export function SharedToggle({ shared, onChange, disabled }: { shared: boolean; onChange: (v: boolean) => void; disabled?: boolean }) {
  return (
    <label className="toggle">
      <input type="checkbox" className="check" checked={shared} disabled={disabled} onChange={(e) => onChange(e.target.checked)} />
      <span>
        Share with household
        <br />
        <span className="small muted">
          {disabled ? 'Only the person who made it can change this' : shared ? 'Everyone in the household can see and edit it' : 'Only you can see it'}
        </span>
      </span>
    </label>
  );
}

export function copyText(text: string) {
  return navigator.clipboard.writeText(text);
}
