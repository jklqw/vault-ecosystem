import type { TemplateBuilderAccessMode, TemplateVisibility } from "@ide/contracts";

export function canUseTemplateBuilder(
  role: string | null | undefined,
  mode: TemplateBuilderAccessMode,
): boolean {
  if (mode === "owner_only") {
    return role === "OWNER";
  }
  if (mode === "admin_only") {
    return role === "OWNER" || role === "ADMIN";
  }
  // users_private: any authenticated user may build PRIVATE templates for themselves.
  return Boolean(role);
}

export function canPublishGlobalTemplate(
  role: string | null | undefined,
  mode: TemplateBuilderAccessMode,
): boolean {
  if (mode === "owner_only") {
    return role === "OWNER";
  }
  return role === "OWNER" || role === "ADMIN";
}

export function canCreateTemplateWithVisibility(
  role: string | null | undefined,
  visibility: TemplateVisibility,
  mode: TemplateBuilderAccessMode,
): boolean {
  if (!canUseTemplateBuilder(role, mode)) {
    return false;
  }
  if (visibility === "GLOBAL") {
    return canPublishGlobalTemplate(role, mode);
  }
  return true;
}

export function canManageTemplate(
  actor: { id: string; role?: string | null },
  template: { ownerId: string; visibility: TemplateVisibility },
  mode: TemplateBuilderAccessMode,
): boolean {
  if (!canUseTemplateBuilder(actor.role, mode)) {
    return false;
  }
  if (actor.role === "OWNER") return true;
  if (mode === "admin_only" && actor.role === "ADMIN") return true;
  if (mode === "users_private") {
    if (template.visibility === "GLOBAL") {
      return actor.role === "ADMIN";
    }
    return template.ownerId === actor.id;
  }
  return false;
}
