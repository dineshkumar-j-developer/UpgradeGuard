import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { ProtectedRoute } from './components/auth/ProtectedRoute';
import { AppShell } from './components/layout/AppShell';
import { ErrorBoundary } from './components/ui';
import { AuthProvider } from './context/AuthContext';
import { AnalysisDetailPage } from './pages/AnalysisDetailPage';
import { AnalysisHistoryPage } from './pages/AnalysisHistoryPage';
import { DependencyComparisonPage } from './pages/DependencyComparisonPage';
import { DependencyGraphPage } from './pages/DependencyGraphPage';
import { GitHubIntegrationPage } from './pages/GitHubIntegrationPage';
import { ImpactRiskPage } from './pages/ImpactRiskPage';
import { LoginPage } from './pages/LoginPage';
import { ProjectsPage } from './pages/ProjectsPage';
import { RegisterPage } from './pages/RegisterPage';
import { UpgradeSimulationPage } from './pages/UpgradeSimulationPage';

export function App() {
  return (
    <ErrorBoundary>
      <AuthProvider>
        <BrowserRouter>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/register" element={<RegisterPage />} />
            <Route element={<ProtectedRoute />}>
              <Route element={<AppShell />}>
                <Route path="/projects" element={<ProjectsPage />} />
                <Route path="/analyses" element={<AnalysisHistoryPage />} />
                <Route path="/github" element={<GitHubIntegrationPage />} />
                <Route path="/analyses/:analysisId" element={<AnalysisDetailPage />} />
                <Route path="/analyses/:analysisId/dependencies" element={<DependencyGraphPage />} />
                <Route path="/analyses/:analysisId/compare" element={<DependencyComparisonPage />} />
                <Route path="/analyses/:analysisId/impact" element={<ImpactRiskPage />} />
                <Route path="/analyses/:analysisId/simulate" element={<UpgradeSimulationPage />} />
              </Route>
            </Route>
            <Route path="*" element={<Navigate to="/projects" replace />} />
          </Routes>
        </BrowserRouter>
      </AuthProvider>
    </ErrorBoundary>
  );
}

export default App;
