import type { ReactNode } from 'react';
import { Button } from './Button';

export function LoadingState({ message = 'Loading...' }: { message?: string }) {
  return (
    <div className="ug-state-panel" role="status" aria-live="polite">
      <p style={{ color: 'var(--ug-text-secondary)', fontWeight: 500 }}>{message}</p>
    </div>
  );
}

export function EmptyState({
  title,
  description,
  action,
}: {
  title: string;
  description?: string;
  action?: ReactNode;
}) {
  return (
    <div className="ug-state-panel">
      <h3>{title}</h3>
      {description && <p style={{ color: 'var(--ug-text-secondary)' }}>{description}</p>}
      {action && <div style={{ marginTop: '0.5rem' }}>{action}</div>}
    </div>
  );
}

export function ErrorState({
  message,
  onRetry,
}: {
  message: string;
  onRetry?: () => void;
}) {
  return (
    <div className="ug-state-panel ug-state-panel-error" role="alert">
      <p style={{ fontWeight: 600 }}>{message}</p>
      {onRetry && (
        <Button variant="secondary" size="sm" onClick={onRetry}>
          Retry
        </Button>
      )}
    </div>
  );
}

export function SuccessBanner({ message, onDismiss }: { message: string; onDismiss?: () => void }) {
  return (
    <div className="ug-banner ug-banner-success" role="status">
      <span>{message}</span>
      {onDismiss && (
        <Button variant="ghost" size="sm" onClick={onDismiss} aria-label="Dismiss notification">
          ×
        </Button>
      )}
    </div>
  );
}

export function ErrorBanner({ message, onDismiss }: { message: string; onDismiss?: () => void }) {
  return (
    <div className="ug-banner ug-banner-error" role="alert">
      <span>{message}</span>
      {onDismiss && (
        <Button variant="ghost" size="sm" onClick={onDismiss} aria-label="Dismiss error">
          ×
        </Button>
      )}
    </div>
  );
}
