CREATE TABLE public.ws_upload_session (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_size BIGINT NOT NULL CHECK (file_size > 0),
    fingerprint CHAR(64) NOT NULL,
    part_count INTEGER NOT NULL CHECK (part_count > 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('UPLOADING', 'COMPLETED', 'CANCELED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT now() + interval '7 days',
    cleaned BOOLEAN NOT NULL DEFAULT false,
    cleanup_attempts INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ws_upload_owner_idx ON public.ws_upload_session(owner_id, updated_at DESC);
CREATE TABLE public.ws_upload_part (
    upload_id UUID NOT NULL REFERENCES public.ws_upload_session(id) ON DELETE CASCADE,
    part_index INTEGER NOT NULL CHECK (part_index >= 0),
    sha256 CHAR(64) NOT NULL,
    PRIMARY KEY (upload_id, part_index)
);
COMMENT ON TABLE public.ws_upload_session IS 'WebSocket 上传任务';
COMMENT ON COLUMN public.ws_upload_session.id IS '任务标识';
COMMENT ON COLUMN public.ws_upload_session.owner_id IS '所属用户';
COMMENT ON COLUMN public.ws_upload_session.file_name IS '原始文件名';
COMMENT ON COLUMN public.ws_upload_session.file_size IS '文件字节数';
COMMENT ON COLUMN public.ws_upload_session.fingerprint IS '分片摘要顺序拼接后的 SHA-256';
COMMENT ON COLUMN public.ws_upload_session.part_count IS '分片数量';
COMMENT ON COLUMN public.ws_upload_session.status IS '上传状态';
COMMENT ON COLUMN public.ws_upload_session.created_at IS '创建时间';
COMMENT ON COLUMN public.ws_upload_session.updated_at IS '更新时间';
COMMENT ON COLUMN public.ws_upload_session.expires_at IS '续传过期时间';
COMMENT ON COLUMN public.ws_upload_session.cleaned IS '临时文件是否已清理';
COMMENT ON COLUMN public.ws_upload_session.cleanup_attempts IS '清理尝试次数';
COMMENT ON TABLE public.ws_upload_part IS 'WebSocket 上传分片';
COMMENT ON COLUMN public.ws_upload_part.upload_id IS '所属任务';
COMMENT ON COLUMN public.ws_upload_part.part_index IS '从零开始的分片序号';
COMMENT ON COLUMN public.ws_upload_part.sha256 IS '分片 SHA-256';
INSERT INTO public.permission (id, code, name, description)
SELECT (SELECT COALESCE(MAX(id), 0) + 1 FROM public.permission),
       'ws_file:manage', 'WebSocket 文件管理', '管理自己的 WebSocket 上传文件'
WHERE NOT EXISTS (SELECT 1 FROM public.permission WHERE code = 'ws_file:manage')
ON CONFLICT (code) DO NOTHING;
