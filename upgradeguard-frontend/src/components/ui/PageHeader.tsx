import type { ReactNode } from 'react';

export interface PageHeaderProps {
  title: string;
  subtitle?: string;
  eyebrow?: ReactNode;
  actions?: ReactNode;
}

export function PageHeader({ title, subtitle, eyebrow, actions }: PageHeaderProps) {
  return (
    <div className="ug-page-header">
      <div>
        {eyebrow && <div style={{ marginBottom: '0.35rem', fontSize: '0.8rem' }}>{eyebrow}</div>}
        <h1>{title}</h1>
        {subtitle && <p className="ug-page-subtitle">{subtitle}</p>}
      </div>
      {actions && <div style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>{actions}</div>}
    </div>
  );
}
