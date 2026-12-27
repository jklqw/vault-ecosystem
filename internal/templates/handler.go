package templates

import (
	"errors"
	"net/http"
	"strings"

	"github.com/jklqw/strata/internal/api"
	"github.com/jklqw/strata/internal/images"
	"github.com/jklqw/strata/internal/sandbox"
)

// RegisterRoutes mounts POST /v1/sandboxes/{id}/commit-template onto mux.
func RegisterRoutes(mux *http.ServeMux, svc *Service) {
	mux.HandleFunc("POST /v1/sandboxes/{id}/commit-template", func(w http.ResponseWriter, r *http.Request) {
		if svc == nil {
			api.WriteError(w, r, http.StatusServiceUnavailable, "templates_unavailable", "template commit service is not configured", nil)
			return
		}
		sandboxID := strings.TrimSpace(r.PathValue("id"))
		var req CommitRequest
		if !api.DecodeJSON(w, r, &req) {
			return
		}
		res, err := svc.CommitTemplate(r.Context(), sandboxID, req)
		if err != nil {
			writeTemplateError(w, r, sandboxID, err)
			return
		}
		api.WriteJSON(w, http.StatusCreated, res)
	})
}

func writeTemplateError(w http.ResponseWriter, r *http.Request, sandboxID string, err error) {
	switch {
	case errors.Is(err, ErrInvalidRequest), errors.Is(err, ErrInvalidScrubPath), errors.Is(err, images.ErrInvalidRef):
		api.WriteError(w, r, http.StatusBadRequest, "invalid_template_request", err.Error(), nil)
	case errors.Is(err, sandbox.ErrNotFound), errors.Is(err, images.ErrNotFound):
		api.WriteError(w, r, http.StatusNotFound, "not_found", err.Error(), map[string]string{"sandbox_id": sandboxID})
	case errors.Is(err, ErrSandboxNotStopped):
		api.WriteError(w, r, http.StatusConflict, "sandbox_not_stopped", err.Error(), map[string]string{"sandbox_id": sandboxID})
	case errors.Is(err, images.ErrAlreadyExists):
		api.WriteError(w, r, http.StatusConflict, "template_version_exists", err.Error(), nil)
	case errors.Is(err, images.ErrTooManyLayers):
		api.WriteError(w, r, http.StatusConflict, "too_many_layers", err.Error(), nil)
	default:
		api.WriteError(w, r, http.StatusInternalServerError, "template_commit_failed", "failed to commit template", err.Error())
	}
}
