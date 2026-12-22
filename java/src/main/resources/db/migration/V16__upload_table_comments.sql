-- 上传任务和分片记录的表与字段说明，重复执行会覆盖已有注释。
COMMENT ON TABLE public.upload_session IS '文件上传任务：记录所属用户、文件信息、续传状态与清理时间';
COMMENT ON COLUMN public.upload_session.id IS '上传任务标识，应用生成的 UUID';
COMMENT ON COLUMN public.upload_session.owner_id IS '任务所属用户的主键，对应 user.id';
COMMENT ON COLUMN public.upload_session.file_name IS '用户选择的原始文件名，用于列表展示和下载';
COMMENT ON COLUMN public.upload_session.file_size IS '文件总大小，单位为字节';
COMMENT ON COLUMN public.upload_session.fingerprint IS '文件指纹，对按顺序拼接的各分片 SHA-256 原始摘要再计算 SHA-256';
COMMENT ON COLUMN public.upload_session.chunk_size IS '标准分片大小，单位为字节，最后一片可能更小';
COMMENT ON COLUMN public.upload_session.chunk_count IS '文件分片总数，空文件为 0';
COMMENT ON COLUMN public.upload_session.status IS '任务状态：UPLOADING 上传中，COMPLETED 已完成，CANCELED 已取消，EXPIRED 已过期';
COMMENT ON COLUMN public.upload_session.created_at IS '任务创建时间';
COMMENT ON COLUMN public.upload_session.updated_at IS '任务最后更新时间';
COMMENT ON COLUMN public.upload_session.expires_at IS '未完成任务的过期时间，成功登记分片后续期';
COMMENT ON COLUMN public.upload_session.cleaned_at IS '终态任务的临时文件和分片记录清理完成时间，NULL 表示尚未清理';

COMMENT ON TABLE public.upload_part IS '上传分片记录：保存已成功登记的分片序号、大小和校验值';
COMMENT ON COLUMN public.upload_part.upload_id IS '所属上传任务，关联 upload_session.id，任务删除时级联删除';
COMMENT ON COLUMN public.upload_part.part_index IS '分片序号，从 0 开始，和 upload_id 组成联合主键';
COMMENT ON COLUMN public.upload_part.size_bytes IS '分片实际大小，单位为字节';
COMMENT ON COLUMN public.upload_part.sha256 IS '分片内容的 SHA-256 摘要，使用 64 位小写十六进制表示';

COMMENT ON INDEX public.upload_active_fingerprint_idx IS '同一用户的相同文件只能有一个上传中的任务';
COMMENT ON INDEX public.upload_owner_updated_idx IS '按用户和更新时间查询上传任务';
COMMENT ON INDEX public.upload_expiry_idx IS '定位待过期的上传任务';
