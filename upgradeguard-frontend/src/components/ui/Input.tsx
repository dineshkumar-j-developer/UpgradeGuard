import { useId, type InputHTMLAttributes, type SelectHTMLAttributes } from 'react';

export interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
  label?: string;
  hint?: string;
  error?: string;
}

export function Input({ label, hint, error, id, className, ...props }: InputProps) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const describedBy = [hint ? `${inputId}-hint` : null, error ? `${inputId}-error` : null]
    .filter(Boolean)
    .join(' ') || undefined;

  return (
    <div className="ug-field">
      {label && (
        <label htmlFor={inputId} className="ug-label">
          {label}
        </label>
      )}
      <input
        id={inputId}
        className={['ug-input', className].filter(Boolean).join(' ')}
        aria-invalid={error ? 'true' : undefined}
        aria-describedby={describedBy}
        {...props}
      />
      {hint && !error && (
        <span id={`${inputId}-hint`} className="ug-field-hint">
          {hint}
        </span>
      )}
      {error && (
        <span id={`${inputId}-error`} className="ug-field-error" role="alert">
          {error}
        </span>
      )}
    </div>
  );
}

export interface SelectProps extends SelectHTMLAttributes<HTMLSelectElement> {
  label?: string;
  hint?: string;
  error?: string;
}

export function Select({ label, hint, error, id, className, children, ...props }: SelectProps) {
  const generatedId = useId();
  const selectId = id ?? generatedId;
  const describedBy = [hint ? `${selectId}-hint` : null, error ? `${selectId}-error` : null]
    .filter(Boolean)
    .join(' ') || undefined;

  return (
    <div className="ug-field">
      {label && (
        <label htmlFor={selectId} className="ug-label">
          {label}
        </label>
      )}
      <select
        id={selectId}
        className={['ug-select', className].filter(Boolean).join(' ')}
        aria-invalid={error ? 'true' : undefined}
        aria-describedby={describedBy}
        {...props}
      >
        {children}
      </select>
      {hint && !error && (
        <span id={`${selectId}-hint`} className="ug-field-hint">
          {hint}
        </span>
      )}
      {error && (
        <span id={`${selectId}-error`} className="ug-field-error" role="alert">
          {error}
        </span>
      )}
    </div>
  );
}
