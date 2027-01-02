import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ApiClientError } from '../api/client';
import { Button, ErrorBanner, Input } from '../components/ui';
import { useAuth } from '../context/useAuth';

export function LoginPage() {
  const { login } = useAuth();
  const navigate = useNavigate();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      await login(email, password);
      navigate('/projects');
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : 'Unable to sign in.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="ug-auth-layout">
      <div className="ug-auth-card">
        <div style={{ display: 'flex', alignItems: 'center', gap: '0.65rem' }}>
          <span className="ug-brand-mark" aria-hidden="true">
            UG
          </span>
          <div>
            <h1>Sign in to UpgradeGuard</h1>
            <p style={{ fontSize: '0.825rem', color: 'var(--ug-text-secondary)' }}>
              Analyze Maven dependencies and upgrade risk safely
            </p>
          </div>
        </div>

        {error && <ErrorBanner message={error} onDismiss={() => setError(null)} />}

        <form onSubmit={handleSubmit} style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
          <Input
            label="Email"
            type="email"
            required
            autoComplete="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
          />
          <Input
            label="Password"
            type="password"
            required
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
          <Button type="submit" variant="primary" disabled={submitting}>
            {submitting ? 'Signing in...' : 'Sign in'}
          </Button>
        </form>

        <p style={{ fontSize: '0.875rem', color: 'var(--ug-text-secondary)', textAlign: 'center' }}>
          Need an account? <Link to="/register">Register</Link>
        </p>
      </div>
    </div>
  );
}
