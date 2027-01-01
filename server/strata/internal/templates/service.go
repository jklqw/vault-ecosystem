package templates

import (
	"context"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"strings"

	"github.com/jklqw/strata/internal/images"
	"github.com/jklqw/strata/internal/layers"
	"github.com/jklqw/strata/internal/sandbox"
)

var (
	// ErrInvalidRequest is returned for malformed slug, tag, or description inputs.
	ErrInvalidRequest = errors.New("invalid template commit request")
	// ErrSandboxNotStopped is returned when a running/paused sandbox cannot be stopped before commit.
	ErrSandboxNotStopped = errors.New("sandbox must be stopped before committing template")

	slugPattern       = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{1,47}$`)
	versionTagPattern = regexp.MustCompile(`^[a-z0-9][a-z0-9._-]{0,31}$`)
	shortVTagPattern  = regexp.MustCompile(`^v(0|[1-9][0-9]*)$`)
)

// CommitRequest is the JSON payload for POST /v1/sandboxes/{id}/commit-template.
type CommitRequest struct {
	TemplateSlug string   `json:"templateSlug"`
	VersionTag   string   `json:"versionTag"`
	Description  string   `json:"description,omitempty"`
	ScrubPaths   []string `json:"scrubPaths,omitempty"`
}

// CommitResult is returned with HTTP 201 Created after scrubbing, sealing, and registering a template image.
type CommitResult struct {
	ID            string      `json:"id"`
	Name          string      `json:"name"`
	Tag           string      `json:"tag"`
	ImageRef      string      `json:"imageRef"`
	CanonicalRef  string      `json:"canonicalRef"`
	Digest        string      `json:"digest"`
	SizeBytes     int64       `json:"sizeBytes"`
	BaseOS        string      `json:"baseOs"`
	Immutable     bool        `json:"immutable"`
	SourceSandbox string      `json:"sourceSandbox"`
	Scrub         ScrubResult `json:"scrub"`
}

// StopFunc optionally stops a running/paused sandbox cleanly prior to snapshotting its rootfs diff.
type StopFunc func(ctx context.Context, sandboxID string) error

// Options configures the template commit Service.
type Options struct {
	Sandboxes  *sandbox.Manager
	LayerStore *layers.Store
	Registry   *images.Registry
	Stop       StopFunc
}

// Service commits scrubbed, immutable template images from sandbox upperdirs.
type Service struct {
	sandboxes  *sandbox.Manager
	layerStore *layers.Store
	registry   *images.Registry
	stop       StopFunc
}

// NewService constructs a template commit Service.
func NewService(opts Options) *Service {
	return &Service{
		sandboxes:  opts.Sandboxes,
		layerStore: opts.LayerStore,
		registry:   opts.Registry,
		stop:       opts.Stop,
	}
}

func normalizeSemver(versionTag string) (string, error) {
	if _, err := images.ParseSemver(versionTag); err == nil {
		return versionTag, nil
	}
	if m := shortVTagPattern.FindStringSubmatch(versionTag); m != nil {
		return m[1] + ".0.0", nil
	}
	return "", fmt.Errorf("%w: versionTag %q must be semver (e.g. 1.0.0) or vN (e.g. v1)", ErrInvalidRequest, versionTag)
}

func copyTree(srcDir, dstDir string) error {
	if _, err := os.Lstat(srcDir); err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		return err
	}
	return filepath.WalkDir(srcDir, func(srcPath string, d fs.DirEntry, walkErr error) error {
		if walkErr != nil {
			return walkErr
		}
		rel, err := filepath.Rel(srcDir, srcPath)
		if err != nil {
			return err
		}
		if rel == "." {
			return nil
		}
		dstPath := filepath.Join(dstDir, rel)
		info, err := d.Info()
		if err != nil {
			return err
		}
		mode := info.Mode()

		switch {
		case d.IsDir():
			if err := os.MkdirAll(dstPath, mode.Perm()|0o700); err != nil { // #nosec G301 -- sealed later by layers.Store.Seal
				return err
			}
			return os.Chmod(dstPath, mode.Perm()|0o700)
		case mode&os.ModeSymlink != 0:
			linkTarget, err := os.Readlink(srcPath)
			if err != nil {
				return err
			}
			return os.Symlink(linkTarget, dstPath)
		case mode.IsRegular():
			if err := os.MkdirAll(filepath.Dir(dstPath), 0o755); err != nil { // #nosec G301
				return err
			}
			in, err := os.Open(srcPath) // #nosec G304 -- walking trusted sandbox upperdir
			if err != nil {
				return err
			}
			defer func() { _ = in.Close() }()
			out, err := os.OpenFile(dstPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, mode.Perm()) // #nosec G304
			if err != nil {
				return err
			}
			if _, err := io.Copy(out, in); err != nil {
				_ = out.Close()
				return err
			}
			return out.Close()
		default:
			// Skip FIFOs, sockets, and device nodes inside upperdir.
			return nil
		}
	})
}

// CommitTemplate scrubs a copy of the sandbox's upperdir, seals it as an immutable
// content-addressed toolchain layer, and registers a new template image manifest.
func (s *Service) CommitTemplate(ctx context.Context, sandboxID string, req CommitRequest) (CommitResult, error) {
	if s.sandboxes == nil || s.layerStore == nil || s.registry == nil {
		return CommitResult{}, errors.New("template commit service is not fully configured")
	}
	slug := strings.TrimSpace(req.TemplateSlug)
	if !slugPattern.MatchString(slug) || strings.Contains(slug, "..") {
		return CommitResult{}, fmt.Errorf("%w: invalid templateSlug %q", ErrInvalidRequest, req.TemplateSlug)
	}
	tag := strings.TrimSpace(req.VersionTag)
	if !versionTagPattern.MatchString(tag) || strings.Contains(tag, "..") {
		return CommitResult{}, fmt.Errorf("%w: invalid versionTag %q", ErrInvalidRequest, req.VersionTag)
	}
	semver, err := normalizeSemver(tag)
	if err != nil {
		return CommitResult{}, err
	}
	desc := strings.TrimSpace(req.Description)
	if len(desc) > 500 {
		return CommitResult{}, fmt.Errorf("%w: description exceeds 500 bytes", ErrInvalidRequest)
	}

	sb, err := s.sandboxes.Get(ctx, sandboxID)
	if err != nil {
		return CommitResult{}, err
	}
	if sb.State == sandbox.StateRunning || sb.State == sandbox.StatePaused {
		if s.stop == nil {
			return CommitResult{}, fmt.Errorf("%w: current state %s", ErrSandboxNotStopped, sb.State)
		}
		if err := s.stop(ctx, sb.ID); err != nil {
			return CommitResult{}, fmt.Errorf("stop sandbox before commit: %w", err)
		}
		sb, err = s.sandboxes.Get(ctx, sandboxID)
		if err != nil {
			return CommitResult{}, err
		}
	}
	if sb.State != sandbox.StateStopped && sb.State != sandbox.StateCreating {
		return CommitResult{}, fmt.Errorf("%w: current state %s", ErrSandboxNotStopped, sb.State)
	}

	parentManifest, err := s.registry.Resolve(ctx, sb.Image)
	if err != nil {
		return CommitResult{}, fmt.Errorf("resolve parent image %q: %w", sb.Image, err)
	}
	if len(parentManifest.Layers)+1 > images.MaxLayers {
		return CommitResult{}, fmt.Errorf("%w: parent image already has %d layers", images.ErrTooManyLayers, len(parentManifest.Layers))
	}

	sbDir, err := s.sandboxes.SandboxDir(sb.ID)
	if err != nil {
		return CommitResult{}, err
	}
	upperDir := filepath.Join(sbDir, "upper")

	st, err := s.layerStore.NewStage("tpl-" + slug)
	if err != nil {
		return CommitResult{}, err
	}
	cleanupStage := true
	defer func() {
		if cleanupStage {
			_ = st.Cleanup()
		}
	}()

	if err := copyTree(upperDir, st.DiffDir); err != nil {
		return CommitResult{}, fmt.Errorf("copy sandbox upperdir: %w", err)
	}
	scrubRes, err := ScrubRootfs(st.DiffDir, req.ScrubPaths)
	if err != nil {
		return CommitResult{}, err
	}

	baseOS := parentManifest.Name
	if parentManifest.Labels != nil {
		if v := strings.TrimSpace(parentManifest.Labels["strata.base_os"]); v != "" {
			baseOS = v
		} else if v := strings.TrimSpace(parentManifest.Labels["strata.os"]); v != "" {
			baseOS = v
		}
	}

	layerLabels := map[string]string{
		"strata.template":       "true",
		"strata.template_slug":  slug,
		"strata.template_tag":   tag,
		"strata.base_os":        baseOS,
		"strata.source_sandbox": sb.ID,
	}
	if desc != "" {
		layerLabels["strata.description"] = desc
	}

	meta, err := s.layerStore.Seal(ctx, st, layers.SealInput{
		Name:         slug,
		Version:      semver,
		Kind:         layers.KindToolchain,
		ParentDigest: parentManifest.BaseDigest,
		Labels:       layerLabels,
	})
	if err != nil {
		return CommitResult{}, fmt.Errorf("seal template layer: %w", err)
	}
	cleanupStage = false

	stack := make([]string, 0, len(parentManifest.Layers)+1)
	stack = append(stack, parentManifest.Layers...)
	stack = append(stack, meta.Digest)

	manifest, err := s.registry.Register(ctx, images.RegisterInput{
		Name:         slug,
		Version:      semver,
		LayerDigests: stack,
		Labels:       layerLabels,
		Overwrite:    false,
	})
	if err != nil {
		return CommitResult{}, err
	}

	var totalBytes int64
	for _, d := range manifest.Layers {
		if lm, lmErr := s.layerStore.VerifyFast(ctx, d); lmErr == nil {
			totalBytes += lm.SizeBytes
		}
	}

	return CommitResult{
		ID:            manifest.ID,
		Name:          manifest.Name,
		Tag:           semver,
		ImageRef:      manifest.Name + ":" + semver,
		CanonicalRef:  manifest.Reference(),
		Digest:        "sha256:" + meta.Digest,
		SizeBytes:     totalBytes,
		BaseOS:        baseOS,
		Immutable:     true,
		SourceSandbox: sb.ID,
		Scrub:         scrubRes,
	}, nil
}
