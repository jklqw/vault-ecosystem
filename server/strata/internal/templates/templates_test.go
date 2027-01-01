package templates_test

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/jklqw/strata/internal/config"
	"github.com/jklqw/strata/internal/imagebuild"
	"github.com/jklqw/strata/internal/images"
	"github.com/jklqw/strata/internal/layers"
	"github.com/jklqw/strata/internal/sandbox"
	"github.com/jklqw/strata/internal/store"
	"github.com/jklqw/strata/internal/templates"
)

func setupTemplateTestEnv(t *testing.T) (*http.ServeMux, *images.Registry, *layers.Store, *sandbox.Manager, string) {
	t.Helper()
	root := t.TempDir()
	db, err := store.Open(context.Background(), filepath.Join(root, "strata.db"))
	if err != nil {
		t.Fatalf("open sqlite: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	t.Cleanup(func() {
		_ = filepath.WalkDir(root, func(p string, d os.DirEntry, err error) error {
			if err == nil && d.IsDir() {
				_ = os.Chmod(p, 0o755)
			}
			return nil
		})
	})

	reqRoot := false
	ls, err := layers.NewStore(layers.Options{
		LayersDir:        filepath.Join(root, "layers"),
		TmpDir:           filepath.Join(root, "tmp"),
		DB:               db,
		RequireRootOwner: &reqRoot,
	})
	if err != nil {
		t.Fatalf("layers.NewStore: %v", err)
	}
	reg, err := images.NewRegistry(images.Options{
		ImagesDir:  filepath.Join(root, "images"),
		LayerStore: ls,
		DB:         db,
	})
	if err != nil {
		t.Fatalf("images.NewRegistry: %v", err)
	}

	// Build & register a built-in base OS image.
	st, err := ls.NewStage("base")
	if err != nil {
		t.Fatalf("NewStage: %v", err)
	}
	if err := os.WriteFile(filepath.Join(st.DiffDir, "os-release"), []byte("ID=ubuntu\nVERSION_ID=24.04\n"), 0o644); err != nil {
		t.Fatalf("write os-release: %v", err)
	}
	baseMeta, err := ls.Seal(context.Background(), st, layers.SealInput{
		Name:    "ubuntu-24.04",
		Version: "1.0.0",
		Kind:    layers.KindBase,
	})
	if err != nil {
		t.Fatalf("seal base: %v", err)
	}
	if _, err := reg.Register(context.Background(), images.RegisterInput{
		Name:         "ubuntu-24.04",
		Version:      "1.0.0",
		LayerDigests: []string{baseMeta.Digest},
		Labels:       map[string]string{"strata.os": "ubuntu-24.04"},
	}); err != nil {
		t.Fatalf("register base: %v", err)
	}

	cfg := config.Default()
	cfg.DataDir = root
	sbxMgr, err := sandbox.NewManager(sandbox.Options{
		Config:   cfg,
		DB:       db,
		Registry: reg,
	})
	if err != nil {
		t.Fatalf("sandbox.NewManager: %v", err)
	}

	tplSvc := templates.NewService(templates.Options{
		Sandboxes:  sbxMgr,
		LayerStore: ls,
		Registry:   reg,
	})

	mux := http.NewServeMux()
	imagebuild.RegisterRoutes(mux, imagebuild.HandlerOptions{
		LayerStore: ls,
		Registry:   reg,
	})
	sandbox.RegisterRoutes(mux, sandbox.HandlerOptions{Manager: sbxMgr})
	templates.RegisterRoutes(mux, tplSvc)

	return mux, reg, ls, sbxMgr, root
}

func TestScrubRootfsAndCommitBootDeleteGuards(t *testing.T) {
	ctx := context.Background()
	mux, reg, ls, sbxMgr, _ := setupTemplateTestEnv(t)

	// Create a builder sandbox from ubuntu-24.04.
	sb, err := sbxMgr.Create(ctx, sandbox.CreateRequest{
		OwnerID:  "owner-1",
		Name:     "builder-1",
		Username: "alice",
		Image:    "ubuntu-24.04@1.0.0",
	})
	if err != nil {
		t.Fatalf("create builder sandbox: %v", err)
	}
	sbDir, err := sbxMgr.SandboxDir(sb.ID)
	if err != nil {
		t.Fatalf("SandboxDir: %v", err)
	}
	upper := filepath.Join(sbDir, "upper")

	// Populate files that MUST be kept and files that MUST be scrubbed.
	write := func(rel, content string) {
		t.Helper()
		full := filepath.Join(upper, rel)
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			t.Fatalf("mkdir %s: %v", rel, err)
		}
		if err := os.WriteFile(full, []byte(content), 0o644); err != nil {
			t.Fatalf("write %s: %v", rel, err)
		}
	}
	write("usr/local/bin/mytool", "#!/bin/sh\necho ok\n")
	write("tmp/secret.tmp", "tmp-secret")
	write("var/tmp/scratch", "var-tmp-secret")
	write("var/cache/apt/archives/pkg.deb", "deb-bytes")
	write("root/.bash_history", "echo root-history-line\n")
	write("home/alice/.bash_history", "echo alice-history-line\n")
	write("home/alice/.zsh_history", "ls -la\n")
	write("home/alice/project/local.env", "SAMPLE_VAR=dummy\n")
	write("etc/ssh/ssh_host_ed25519_key", "dummy-ssh-host-fixture")
	write("opt/custom-cache/stale", "wipe-me")

	// Reject traversal in scrubPaths.
	badBody, _ := json.Marshal(templates.CommitRequest{
		TemplateSlug: "custom-dev",
		VersionTag:   "1.0.0",
		ScrubPaths:   []string{"../../etc/passwd"},
	})
	badRec := httptest.NewRecorder()
	mux.ServeHTTP(badRec, httptest.NewRequest(http.MethodPost, "/v1/sandboxes/"+sb.ID+"/commit-template", bytes.NewReader(badBody)))
	if badRec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 on traversal scrubPath, got %d: %s", badRec.Code, badRec.Body.String())
	}

	// Commit clean immutable template.
	commitBody, _ := json.Marshal(templates.CommitRequest{
		TemplateSlug: "custom-dev",
		VersionTag:   "1.0.0",
		Description:  "Custom dev environment",
		ScrubPaths:   []string{"opt/custom-cache"},
	})
	rec := httptest.NewRecorder()
	mux.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/v1/sandboxes/"+sb.ID+"/commit-template", bytes.NewReader(commitBody)))
	if rec.Code != http.StatusCreated {
		t.Fatalf("expected 201 committing template, got %d: %s", rec.Code, rec.Body.String())
	}
	var committed templates.CommitResult
	if err := json.Unmarshal(rec.Body.Bytes(), &committed); err != nil {
		t.Fatalf("decode commit result: %v", err)
	}
	if !strings.HasPrefix(committed.Digest, "sha256:") || len(committed.Digest) != len("sha256:")+64 {
		t.Fatalf("unexpected digest: %q", committed.Digest)
	}
	if committed.ImageRef != "custom-dev:1.0.0" || !committed.Immutable {
		t.Fatalf("unexpected commit result: %+v", committed)
	}

	// Verify source sandbox upperdir was NOT mutated.
	if _, err := os.Stat(filepath.Join(upper, "home/alice/project/local.env")); err != nil {
		t.Fatalf("source sandbox upperdir must remain untouched: %v", err)
	}

	// Verify sealed template layer contains kept tool and NONE of the scrubbed files.
	layerDigest := strings.TrimPrefix(committed.Digest, "sha256:")
	diffDir := filepath.Join(ls.LayersDir(), layerDigest, "diff")
	if _, err := os.Stat(filepath.Join(diffDir, "usr/local/bin/mytool")); err != nil {
		t.Fatalf("expected usr/local/bin/mytool preserved in sealed layer: %v", err)
	}
	for _, scrubbed := range []string{
		"tmp/secret.tmp",
		"var/tmp/scratch",
		"var/cache/apt/archives/pkg.deb",
		"root/.bash_history",
		"home/alice/.bash_history",
		"home/alice/.zsh_history",
		"home/alice/project/local.env",
		"etc/ssh/ssh_host_ed25519_key",
		"opt/custom-cache",
	} {
		if _, err := os.Lstat(filepath.Join(diffDir, scrubbed)); !os.IsNotExist(err) {
			t.Fatalf("expected %s to be scrubbed from sealed layer, stat err=%v", scrubbed, err)
		}
	}

	// Verify GET /v1/images catalog lists both built-in and custom template with additive fields.
	lsRec := httptest.NewRecorder()
	mux.ServeHTTP(lsRec, httptest.NewRequest(http.MethodGet, "/v1/images", nil))
	if lsRec.Code != http.StatusOK {
		t.Fatalf("GET /v1/images status %d: %s", lsRec.Code, lsRec.Body.String())
	}
	var catalog struct {
		Images []images.CatalogEntry `json:"images"`
	}
	if err := json.Unmarshal(lsRec.Body.Bytes(), &catalog); err != nil {
		t.Fatalf("decode catalog: %v", err)
	}
	if len(catalog.Images) != 2 {
		t.Fatalf("expected 2 catalog images, got %d", len(catalog.Images))
	}

	// Built-in base image MUST reject DELETE with 403.
	delBuiltin := httptest.NewRecorder()
	mux.ServeHTTP(delBuiltin, httptest.NewRequest(http.MethodDelete, "/v1/images/ubuntu-24.04@1.0.0", nil))
	if delBuiltin.Code != http.StatusForbidden {
		t.Fatalf("expected 403 deleting builtin base image, got %d: %s", delBuiltin.Code, delBuiltin.Body.String())
	}

	// Boot a new sandbox from "custom-dev:1.0.0" (colon syntax!).
	if _, err := reg.Resolve(ctx, committed.ImageRef); err != nil {
		t.Fatalf("expected Resolve(%q) to succeed: %v", committed.ImageRef, err)
	}
	sb2, err := sbxMgr.Create(ctx, sandbox.CreateRequest{
		OwnerID:  "owner-2",
		Name:     "from-tpl",
		Username: "bob",
		Image:    committed.ImageRef,
	})
	if err != nil {
		t.Fatalf("create sandbox from template: %v", err)
	}

	// Deleting template while referenced by sb2 MUST return 409 image_in_use.
	delInUse := httptest.NewRecorder()
	mux.ServeHTTP(delInUse, httptest.NewRequest(http.MethodDelete, "/v1/images/"+committed.ID, nil))
	if delInUse.Code != http.StatusConflict {
		t.Fatalf("expected 409 deleting in-use template, got %d: %s", delInUse.Code, delInUse.Body.String())
	}

	// After deleting sb2, deleting unreferenced template by ID MUST succeed (200).
	if _, err := sbxMgr.Delete(ctx, sb2.ID, true); err != nil {
		t.Fatalf("delete sb2: %v", err)
	}
	delOk := httptest.NewRecorder()
	mux.ServeHTTP(delOk, httptest.NewRequest(http.MethodDelete, "/v1/images/"+committed.ID, nil))
	if delOk.Code != http.StatusOK {
		t.Fatalf("expected 200 deleting unreferenced template, got %d: %s", delOk.Code, delOk.Body.String())
	}
}
