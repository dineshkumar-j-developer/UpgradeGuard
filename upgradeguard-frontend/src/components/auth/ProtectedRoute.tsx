import { Navigate, Outlet } from 'react-router-dom';
import { useAuth } from '../../context/useAuth';

export function ProtectedRoute() {
  const { user, isLoading } = useAuth();

  if (isLoading) {
    return <div role="status" style={{ padding: '2rem', textAlign: 'center' }}>Restoring session...</div>;
  }

  if (!user) {
    return <Navigate to="/login" replace />;
  }

  return <Outlet />;
}
