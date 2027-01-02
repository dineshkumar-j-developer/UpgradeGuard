// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AppShell } from '../components/layout/AppShell';
import { Badge, Button, Dialog, EmptyState, ErrorState, Input, LoadingState, SuccessBanner } from '../components/ui';
import { AuthContext } from '../context/useAuth';

afterEach(() => {
  cleanup();
});

describe('Design System Foundation', () => {
  it('renders Button, Badge, and Input with accessible error wiring', () => {
    render(
      <div>
        <Button variant="primary">Save</Button>
        <Badge tone="unknown">UNKNOWN</Badge>
        <Input label="Project Name" error="Name is required" />
      </div>,
    );

    expect(screen.getByRole('button', { name: 'Save' }).className).toContain('ug-btn-primary');
    expect(screen.getByText('UNKNOWN').className).toContain('ug-badge-unknown');
    const input = screen.getByLabelText('Project Name');
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(screen.getByRole('alert').textContent).toBe('Name is required');
  });

  it('supports Escape key closing on Dialog', () => {
    const onClose = vi.fn();
    render(
      <Dialog open={true} title="Connect Repository" onClose={onClose}>
        <p>Dialog body</p>
      </Dialog>,
    );

    expect(screen.getByRole('dialog', { name: 'Connect Repository' })).toBeTruthy();
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('traps Tab and Shift+Tab inside Dialog and restores focus on close', () => {
    const onClose = vi.fn();
    const { rerender } = render(
      <div>
        <button type="button">Launcher</button>
        <Dialog open={false} title="Trap Modal" onClose={onClose}>
          <input aria-label="First field" />
          <button type="button">Submit</button>
        </Dialog>
      </div>,
    );

    const launcher = screen.getByRole('button', { name: 'Launcher' });
    launcher.focus();
    expect(document.activeElement).toBe(launcher);

    rerender(
      <div>
        <button type="button">Launcher</button>
        <Dialog open={true} title="Trap Modal" onClose={onClose}>
          <input aria-label="First field" />
          <button type="button">Submit</button>
        </Dialog>
      </div>,
    );

    const dialog = screen.getByRole('dialog', { name: 'Trap Modal' });
    const closeBtn = screen.getByRole('button', { name: 'Close dialog' });
    const submitBtn = screen.getByRole('button', { name: 'Submit' });

    expect(dialog.getAttribute('aria-modal')).toBe('true');
    expect(document.activeElement).toBe(dialog);

    // Shift+Tab from dialog wraps to last focusable element (Submit).
    fireEvent.keyDown(window, { key: 'Tab', shiftKey: true });
    expect(document.activeElement).toBe(submitBtn);

    // Tab from last focusable element wraps to first focusable element (Close dialog).
    fireEvent.keyDown(window, { key: 'Tab' });
    expect(document.activeElement).toBe(closeBtn);

    // Shift+Tab from first focusable element wraps back to last (Submit).
    fireEvent.keyDown(window, { key: 'Tab', shiftKey: true });
    expect(document.activeElement).toBe(submitBtn);

    // Escape triggers close.
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);

    // Closing restores focus to Launcher.
    rerender(
      <div>
        <button type="button">Launcher</button>
        <Dialog open={false} title="Trap Modal" onClose={onClose}>
          <input aria-label="First field" />
          <button type="button">Submit</button>
        </Dialog>
      </div>,
    );
    expect(document.activeElement).toBe(launcher);
  });

  it('renders loading, empty, error with retry, and success state panels', () => {
    const onRetry = vi.fn();
    render(
      <div>
        <LoadingState message="Loading analysis..." />
        <EmptyState title="No snapshots" description="Run your first analysis." />
        <ErrorState message="Request failed" onRetry={onRetry} />
        <SuccessBanner message="Saved successfully" />
      </div>,
    );

    expect(screen.getByText('Loading analysis...')).toBeTruthy();
    expect(screen.getByText('No snapshots')).toBeTruthy();
    expect(screen.getByText('Saved successfully')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it('renders responsive AppShell with skip link, sidebar navigation, and drawer toggle', () => {
    const logout = vi.fn().mockResolvedValue(undefined);
    render(
      <AuthContext.Provider
        value={{
          user: {
            id: 'u1',
            email: 'dev@upgradeguard.dev',
            displayName: 'Dev User',
            status: 'ACTIVE',
            createdAt: '2027-01-01T00:00:00Z',
          },
          isLoading: false,
          login: vi.fn(),
          register: vi.fn(),
          logout,
        }}
      >
        <MemoryRouter initialEntries={['/projects']}>
          <Routes>
            <Route element={<AppShell />}>
              <Route path="/projects" element={<div>Projects Content</div>} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    );

    expect(screen.getByText('Skip to main content')).toBeTruthy();
    expect(screen.getByRole('link', { name: /Projects & Repos/i })).toBeTruthy();
    expect(screen.getByText('Dev User')).toBeTruthy();

    const toggle = screen.getByRole('button', { name: 'Toggle navigation menu' });
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    fireEvent.click(toggle);
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
  });
});
