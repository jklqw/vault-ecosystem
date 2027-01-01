import { Role } from '@prisma/client';
import {
  ROLE_RANK as SHARED_ROLE_RANK,
  canComment as sharedCanComment,
  canWriteDocument,
  highestRole as sharedHighestRole,
  roleAtLeast as sharedRoleAtLeast,
} from '@syncboard/shared';

export { Role };

/** Single source of truth imported from `@syncboard/shared`. */
export const ROLE_RANK: Record<Role, number> = SHARED_ROLE_RANK;

export function roleAtLeast(actual: Role | null | undefined, required: Role): boolean {
  return sharedRoleAtLeast(actual, required);
}

/** Roles permitted to mutate durable board elements / Y.Doc state. */
export function canWriteBoard(role: Role | null | undefined): boolean {
  return canWriteDocument(role);
}

/** Roles permitted to pin or resolve comments (commenter included). */
export function canComment(role: Role | null | undefined): boolean {
  return sharedCanComment(role);
}

export function highestRole(a: Role | null, b: Role | null): Role | null {
  return sharedHighestRole(a, b);
}
