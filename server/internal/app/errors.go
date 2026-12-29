package app

import "net/http"

type apiError struct {
	status int
	code   string
}

func (e *apiError) Error() string { return e.code }

var (
	errBadRequest     = &apiError{http.StatusBadRequest, "bad_request"}
	errBadBatch       = &apiError{http.StatusBadRequest, "bad_batch"}
	errUnauthorized   = &apiError{http.StatusUnauthorized, "unauthorized"}
	errInvite         = &apiError{http.StatusForbidden, "invalid_invitation"}
	errForbidden      = &apiError{http.StatusForbidden, "forbidden"}
	errNotFound       = &apiError{http.StatusNotFound, "not_found"}
	errConflict       = &apiError{http.StatusConflict, "conflict"}
	errOffset         = &apiError{http.StatusConflict, "wrong_offset"}
	errUploadBusy     = &apiError{http.StatusConflict, "upload_busy"}
	errFamilyExists   = &apiError{http.StatusConflict, "family_exists"}
	errDeviceExists   = &apiError{http.StatusConflict, "device_exists"}
	errTooManyDevices = &apiError{http.StatusConflict, "too_many_devices"}
	errCursorReset    = &apiError{http.StatusGone, "cursor_reset"}
	errTooLarge       = &apiError{http.StatusRequestEntityTooLarge, "too_large"}
	errChecksum       = &apiError{http.StatusUnprocessableEntity, "checksum_mismatch"}
	errRateLimited    = &apiError{http.StatusTooManyRequests, "rate_limited"}
	errTooManyInvites = &apiError{http.StatusTooManyRequests, "too_many_invitations"}
	errTooManyUploads = &apiError{http.StatusTooManyRequests, "too_many_uploads"}
	errQuota          = &apiError{http.StatusInsufficientStorage, "quota_exceeded"}
	errNoSpace        = &apiError{http.StatusInsufficientStorage, "disk_full"}
)
