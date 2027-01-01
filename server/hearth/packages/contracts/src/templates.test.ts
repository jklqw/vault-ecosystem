import { describe, expect, it } from "vitest";
import {
  CreateTemplateSchema,
  StartBuildSessionSchema,
  TemplateBuilderAccessModeSchema,
  TemplateSlugSchema,
  TemplateVersionTagSchema,
} from "./templates.js";

describe("template contracts (H065)", () => {
  it("validates slugs, version tags, and access modes strictly", () => {
    expect(TemplateSlugSchema.parse("python-ml-312")).toBe("python-ml-312");
    expect(() => TemplateSlugSchema.parse("Bad_Slug")).toThrow();
    expect(() => TemplateSlugSchema.parse("../escape")).toThrow();
    expect(() => TemplateSlugSchema.parse("a")).toThrow();

    expect(TemplateVersionTagSchema.parse("1.0.0")).toBe("1.0.0");
    expect(TemplateVersionTagSchema.parse("v1")).toBe("v1");
    expect(() => TemplateVersionTagSchema.parse("v1;rm -rf /")).toThrow();
    expect(() => TemplateVersionTagSchema.parse("1..0")).toThrow();

    expect(TemplateBuilderAccessModeSchema.parse("owner_only")).toBe("owner_only");
    expect(TemplateBuilderAccessModeSchema.parse("admin_only")).toBe("admin_only");
    expect(TemplateBuilderAccessModeSchema.parse("users_private")).toBe("users_private");
    expect(() => TemplateBuilderAccessModeSchema.parse("public")).toThrow();
  });

  it("rejects traversal in build session baseImageRef and accepts clean inputs", () => {
    const ok = CreateTemplateSchema.parse({
      slug: "node-22-dev",
      name: "Node 22 Dev",
    });
    expect(ok.visibility).toBe("PRIVATE");
    expect(ok.baseOs).toBe("ubuntu-24.04");

    const session = StartBuildSessionSchema.parse({
      templateId: "tpl_1",
      targetVersion: "1.0.0",
      baseImageRef: "ubuntu-24.04:1.0.1",
    });
    expect(session.ttlMinutes).toBe(60);
    expect(() =>
      StartBuildSessionSchema.parse({
        templateId: "tpl_1",
        targetVersion: "1.0.0",
        baseImageRef: "ubuntu-24.04/../../evil",
      }),
    ).toThrow();
  });
});
