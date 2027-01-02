import type { HTMLAttributes, TableHTMLAttributes } from 'react';

export function DataTableContainer({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return <div className={['ug-table-wrap', className].filter(Boolean).join(' ')} {...props} />;
}

export function DataTable({ className, ...props }: TableHTMLAttributes<HTMLTableElement>) {
  return <table className={['ug-table', className].filter(Boolean).join(' ')} {...props} />;
}
