ALTER TABLE public.upload_session
    ADD COLUMN cleanup_attempts INTEGER NOT NULL DEFAULT 0 CHECK (cleanup_attempts >= 0),
    ADD COLUMN cleanup_next_at TIMESTAMPTZ,
    ADD COLUMN cleanup_lease UUID,
    ADD COLUMN cleanup_error VARCHAR(200);

COMMENT ON COLUMN public.upload_session.cleanup_attempts IS '后台清理已尝试次数';
COMMENT ON COLUMN public.upload_session.cleanup_next_at IS '下次清理时间，执行期间用作租约到期时间';
COMMENT ON COLUMN public.upload_session.cleanup_lease IS '当前后台清理任务的租约标识';
COMMENT ON COLUMN public.upload_session.cleanup_error IS '最近一次清理失败的安全提示';

CREATE INDEX upload_cleanup_pending_idx ON public.upload_session (cleanup_next_at, updated_at)
    WHERE status <> 'UPLOADING' AND cleaned_at IS NULL;
