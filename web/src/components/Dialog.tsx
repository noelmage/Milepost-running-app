import { ReactNode, useLayoutEffect, useRef } from 'react';

interface DialogProps {
  label: string;
  onDismiss: () => void;
  children: ReactNode;
}

export function Dialog({ label, onDismiss, children }: DialogProps) {
  const ref = useRef<HTMLDialogElement>(null);
  useLayoutEffect(() => {
    const dialog = ref.current!;
    const opener = document.activeElement;
    dialog.showModal();
    dialog.querySelector<HTMLElement>('[data-initial-focus]')?.focus();
    return () => {
      dialog.close();
      if (opener instanceof HTMLElement && opener.isConnected) opener.focus();
    };
  }, []);

  return (
    <dialog
      ref={ref}
      aria-label={label}
      className="fixed inset-0 m-0 h-full max-h-none w-full max-w-none border-0 bg-transparent p-0 text-inherit backdrop:bg-black/50"
      onCancel={event => {
        event.preventDefault();
        onDismiss();
      }}
      onKeyDown={event => {
        if (event.key !== 'Tab') return;
        const items = [...event.currentTarget.querySelectorAll<HTMLElement>(
          'button:enabled, input:enabled, textarea:enabled, select:enabled, a[href], [tabindex="0"]',
        )].filter(item => item.tabIndex >= 0 && item.getClientRects().length);
        const first = items[0];
        const last = items.at(-1);
        if (!first || !last) {
          event.preventDefault();
        } else if (document.activeElement === (event.shiftKey ? first : last)) {
          event.preventDefault();
          (event.shiftKey ? last : first).focus();
        }
      }}
    >
      <div className="flex min-h-full items-end justify-center p-3 sm:items-center sm:p-4">
        {children}
      </div>
    </dialog>
  );
}
