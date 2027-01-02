import type { HTMLAttributes } from 'react';

export function Card({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return <div className={['ug-card', className].filter(Boolean).join(' ')} {...props} />;
}

export function CardHeader({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return <div className={['ug-card-header', className].filter(Boolean).join(' ')} {...props} />;
}

export function CardBody({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return <div className={['ug-card-body', className].filter(Boolean).join(' ')} {...props} />;
}

export function CardFooter({ className, ...props }: HTMLAttributes<HTMLDivElement>) {
  return <div className={['ug-card-footer', className].filter(Boolean).join(' ')} {...props} />;
}
