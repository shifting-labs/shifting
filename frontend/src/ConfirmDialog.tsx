/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import { Button } from '@shifting/ui/slate';
import { useId, useRef, type ReactNode } from 'react';
import { LoaderCircle } from 'lucide-react';
import { useModalDialog } from './useModalDialog';
import './css/confirm-dialog.css';

interface ConfirmDialogProps {
  title: string;
  children: ReactNode;
  confirmLabel: string;
  extraAction?: ReactNode;
  cancelLabel?: string;
  busy?: boolean;
  confirmDisabled?: boolean;
  destructive?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

export function ConfirmDialog({ title, children, extraAction, confirmLabel, cancelLabel = 'Cancel', busy = false, confirmDisabled = false, destructive = false, onConfirm, onCancel }: ConfirmDialogProps) {
  const cancelRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(cancelRef);
  const id = useId();

  return (
    <dialog
      ref={dialogRef}
      className="sh-confirm-dialog"
      aria-labelledby={`${id}-title`}
      aria-describedby={`${id}-body`}
      aria-modal="true"
      aria-busy={busy}
      onCancel={(event) => {
        // React hands a dialog's cancel to its ancestors; a confirm inside another dialog must not close that one too.
        event.preventDefault();
        event.stopPropagation();
        if (!busy) onCancel();
      }}
      onKeyDown={(event) => event.stopPropagation()}
    >
      <h2 id={`${id}-title`} className="sh-confirm-dialog__title">{title}</h2>
      <div id={`${id}-body`} className="sh-confirm-dialog__body">{children}</div>
      <div className="sh-confirm-dialog__actions">
        {extraAction}
        <Button variant="outline" size="sm" ref={cancelRef} type="button" className="sh-button" disabled={busy} onClick={onCancel}>{cancelLabel}</Button>
        <Button variant={destructive ? destructive ? 'destructive' : 'outline' : 'default'} size="sm" type="button" className={`sh-button ${destructive ? 'sh-confirm-dialog__confirm is-destructive' : 'sh-button--primary'}`} disabled={busy || confirmDisabled} onClick={onConfirm}>
          {busy && <span className="sh-spinner is-spinning"><LoaderCircle size={14} className="sh-confirm-dialog__spinner" aria-hidden="true" /></span>}
          {confirmLabel}
        </Button>
      </div>
    </dialog>
  );
}
