-- 上传会话及分片状态由数据库持久化，文件内容存放在所有 API 实例共享的磁盘。
CREATE TABLE public.upload_session (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_size BIGINT NOT NULL CHECK (file_size >= 0),
    fingerprint CHAR(64) NOT NULL,
    chunk_size INTEGER NOT NULL CHECK (chunk_size > 0),
    chunk_count INTEGER NOT NULL CHECK (chunk_count >= 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('UPLOADING', 'COMPLETED', 'CANCELED', 'EXPIRED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    cleaned_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX upload_active_fingerprint_idx ON public.upload_session (owner_id, fingerprint, file_size)
    WHERE status = 'UPLOADING';
CREATE INDEX upload_owner_updated_idx ON public.upload_session (owner_id, updated_at DESC);
CREATE INDEX upload_expiry_idx ON public.upload_session (expires_at) WHERE status = 'UPLOADING';
CREATE TABLE public.upload_part (
    upload_id UUID NOT NULL REFERENCES public.upload_session(id) ON DELETE CASCADE,
    part_index INTEGER NOT NULL CHECK (part_index >= 0),
    size_bytes INTEGER NOT NULL CHECK (size_bytes >= 0),
    sha256 CHAR(64) NOT NULL,
    PRIMARY KEY (upload_id, part_index)
);
INSERT INTO public.permission (id, code, name, description)
SELECT (SELECT COALESCE(MAX(id), 0) + 1 FROM public.permission),
       'file:manage', '文件上传与管理', '上传、查看、下载和删除自己的文件'
WHERE NOT EXISTS (SELECT 1 FROM public.permission WHERE code = 'file:manage')
ON CONFLICT (code) DO NOTHING;
