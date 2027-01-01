import { z } from 'zod';

export const RoleSchema = z.enum(['OWNER', 'EDITOR', 'COMMENTER', 'VIEWER']);
export type Role = z.infer<typeof RoleSchema>;

export const ROLE_RANK: Record<Role, number> = {
  OWNER: 3,
  EDITOR: 2,
  COMMENTER: 1,
  VIEWER: 0,
};

export function roleAtLeast(actual: Role | null | undefined, required: Role): boolean {
  if (!actual) return false;
  return ROLE_RANK[actual] >= ROLE_RANK[required];
}

export function highestRole(a: Role | null, b: Role | null): Role | null {
  if (!a) return b;
  if (!b) return a;
  return ROLE_RANK[a] >= ROLE_RANK[b] ? a : b;
}

/** Roles allowed to write durable CRDT document updates over the wire. */
export function canWriteDocument(role: Role | null | undefined): boolean {
  return roleAtLeast(role, 'EDITOR');
}

export function canComment(role: Role | null | undefined): boolean {
  return roleAtLeast(role, 'COMMENTER');
}

export const SetRoleSchema = z.object({ role: RoleSchema });
export const InviteSchema = z.object({
  email: z.string().email().optional(),
  username: z.string().min(2).max(64).optional(),
  role: RoleSchema,
});
export const ShareLinkSchema = z.object({
  role: z.enum(['VIEWER', 'COMMENTER', 'EDITOR']),
});
