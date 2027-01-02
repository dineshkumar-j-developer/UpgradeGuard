import { useEffect, useState } from 'react';
import { Link, NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../../context/useAuth';
import { Button } from '../ui';

function getInitials(name: string | undefined, email: string | undefined): string {
  const source = (name || email || 'UG').trim();
  const parts = source.split(/\s+/);
  if (parts.length >= 2) {
    return `${parts[0][0]}${parts[1][0]}`.toUpperCase();
  }
  return source.slice(0, 2).toUpperCase();
}

export function AppShell() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const [sidebarOpen, setSidebarOpen] = useState(false);

  useEffect(() => {
    if (!sidebarOpen) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setSidebarOpen(false);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [sidebarOpen]);

  const handleLogout = async () => {
    await logout();
    navigate('/login');
  };

  return (
    <div className="ug-shell">
      <a href="#main-content" className="ug-skip-link">
        Skip to main content
      </a>

      <div
        className={`ug-sidebar-backdrop${sidebarOpen ? ' open' : ''}`}
        aria-hidden="true"
        onClick={() => setSidebarOpen(false)}
      />

      <aside
        id="ug-sidebar-nav"
        className={`ug-sidebar${sidebarOpen ? ' open' : ''}`}
        aria-label="Workspace sidebar"
      >
        <Link to="/projects" className="ug-sidebar-brand" onClick={() => setSidebarOpen(false)}>
          <span className="ug-brand-mark" aria-hidden="true">
            UG
          </span>
          <span>UpgradeGuard</span>
        </Link>

        <nav className="ug-sidebar-nav" aria-label="Main navigation">
          <div>
            <div className="ug-nav-group-label">Workspace</div>
            <ul className="ug-nav-list">
              <li>
                <NavLink
                  to="/projects"
                  className={({ isActive }) => `ug-nav-link${isActive ? ' active' : ''}`}
                  onClick={() => setSidebarOpen(false)}
                >
                  <span>Projects &amp; Repos</span>
                </NavLink>
              </li>
              <li>
                <NavLink
                  to="/analyses"
                  className={({ isActive }) => `ug-nav-link${isActive ? ' active' : ''}`}
                  onClick={() => setSidebarOpen(false)}
                >
                  <span>Analysis History</span>
                </NavLink>
              </li>
              <li>
                <NavLink
                  to="/github"
                  className={({ isActive }) => `ug-nav-link${isActive ? ' active' : ''}`}
                  onClick={() => setSidebarOpen(false)}
                >
                  <span>GitHub Integration</span>
                </NavLink>
              </li>
            </ul>
          </div>

          <div>
            <div className="ug-nav-group-label">Analysis</div>
            <ul className="ug-nav-list">
              <li>
                <span className="ug-nav-link" aria-disabled="true" style={{ opacity: 0.72, cursor: 'default' }}>
                  <span>Dependency Graph</span>
                  <span className="ug-nav-pill">Snapshot</span>
                </span>
              </li>
              <li>
                <span className="ug-nav-link" aria-disabled="true" style={{ opacity: 0.72, cursor: 'default' }}>
                  <span>Comparisons</span>
                  <span className="ug-nav-pill">Snapshot</span>
                </span>
              </li>
            </ul>
          </div>
        </nav>
      </aside>

      <div className="ug-shell-main">
        <header className="ug-topbar">
          <div className="ug-topbar-left">
            <button
              type="button"
              className="ug-mobile-menu-btn"
              aria-label="Toggle navigation menu"
              aria-expanded={sidebarOpen}
              aria-controls="ug-sidebar-nav"
              onClick={() => setSidebarOpen((open) => !open)}
            >
              ☰
            </button>
            <span style={{ fontSize: '0.85rem', color: 'var(--ug-text-secondary)', fontWeight: 500 }}>
              Maven Upgrade Safety Platform
            </span>
          </div>

          <div className="ug-topbar-user">
            {user && (
              <>
                <span className="ug-user-avatar" aria-hidden="true">
                  {getInitials(user.displayName, user.email)}
                </span>
                <div className="ug-user-meta">
                  <span className="ug-user-name">{user.displayName}</span>
                  <span className="ug-user-email">{user.email}</span>
                </div>
              </>
            )}
            <Button variant="secondary" size="sm" onClick={handleLogout}>
              Sign out
            </Button>
          </div>
        </header>

        <main id="main-content" className="ug-content" tabIndex={-1}>
          <Outlet />
        </main>
      </div>
    </div>
  );
}
