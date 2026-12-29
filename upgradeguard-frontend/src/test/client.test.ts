import { beforeEach, describe, expect, it, vi } from 'vitest';
import { api, getAccessToken, setAccessToken } from '../api/client';

describe('API client in-memory auth', () => {
  beforeEach(() => {
    setAccessToken(null);
    vi.restoreAllMocks();
  });

  it('stores access token only in memory and never writes to localStorage', async () => {
    const setItemSpy = vi.spyOn(Storage.prototype, 'setItem');
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      json: async () => ({
        data: {
          accessToken: 'jwt.in.memory',
          tokenType: 'Bearer',
          expiresInSeconds: 900,
          user: { id: 'u1', email: 'dev@upgradeguard.dev', displayName: 'Dev', status: 'ACTIVE', createdAt: '2026-12-28T00:00:00Z' },
        },
        meta: { requestId: 'req-1' },
      }),
    });
    vi.stubGlobal('fetch', fetchMock);

    const auth = await api.login('dev@upgradeguard.dev', 'VeryStrongPassword!2026');
    setAccessToken(auth.accessToken);

    expect(getAccessToken()).toBe('jwt.in.memory');
    expect(setItemSpy).not.toHaveBeenCalled();
  });
});
