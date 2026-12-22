-- Remove HTTP upload metadata and its permission. WebSocket upload tables remain.
DELETE FROM public.role_permission rp
USING public.permission p
WHERE rp.permission_id = p.id AND p.code = 'file:manage';
DELETE FROM public.permission WHERE code = 'file:manage';
DROP TABLE IF EXISTS public.upload_part;
DROP TABLE IF EXISTS public.upload_session;
