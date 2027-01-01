import { hashShareToken, verifyShareTokenHash } from './permissions.service';

describe('shareTokenHash verification (Phase 5 Audit Fix)', () => {
  it('verifies raw share token via SHA-256 + timingSafeEqual without storing plaintext', () => {
    const rawToken = 'sbd_share_secret_token_0123456789abcdef';
    const digest = hashShareToken(rawToken);

    expect(digest).toMatch(/^[0-9a-f]{64}$/);
    expect(digest).not.toContain(rawToken);
    expect(verifyShareTokenHash(rawToken, digest)).toBe(true);
    expect(verifyShareTokenHash(`${rawToken}!`, digest)).toBe(false);
    expect(verifyShareTokenHash('short', digest)).toBe(false);
  });
});
