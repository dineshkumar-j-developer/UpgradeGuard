import { Link, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../../context/useAuth';

export function AppShell() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();

  const handleLogout = async () => {
    await logout();
    navigate('/login');
  };

  return (
    <div style={{ minHeight: '100vh', display: 'flex', flexDirection: 'column', fontFamily: 'system-ui, sans-serif' }}>
      <header style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '0.75rem 1.5rem', borderBottom: '1px solid #e2e8f0' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: '1.5rem' }}>
          <Link to="/projects" style={{ fontWeight: 700, fontSize: '1.125rem', textDecoration: 'none', color: '#0f172a' }}>
            UpgradeGuard
          </Link>
          <nav aria-label="Main navigation">
            <Link to="/projects" style={{ color: '#334155', textDecoration: 'none', fontWeight: 500 }}>
              Projects
            </Link>
          </nav>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: '1rem' }}>
          {user && <span style={{ fontSize: '0.875rem', color: '#475569' }}>{user.displayName} ({user.email})</span>}
          <button type="button" onClick={handleLogout} style={{ padding: '0.4rem 0.85rem', cursor: 'pointer' }}>
            Sign out
          </button>
        </div>
      </header>
      <main style={{ flex: 1, padding: '1.5rem', maxWidth: '960px', width: '100%', margin: '0 auto' }}>
        <Outlet />
      </main>
    </div>
  );
}
