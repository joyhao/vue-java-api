-- Remove canceled WebSocket tasks whose files have already been cleaned.
DELETE FROM public.ws_upload_session
WHERE status = 'CANCELED' AND cleaned = true;
