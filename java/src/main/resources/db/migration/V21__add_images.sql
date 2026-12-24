-- 图片文件登记表：本地扫描入库的图片文件与元数据。
-- id 由相对路径算出，同一个文件每次同步 id 都不变，才能做到增量同步。
CREATE TABLE IF NOT EXISTS public.image (
    id VARCHAR(36) PRIMARY KEY,
    name VARCHAR(512) NOT NULL,
    relative_path VARCHAR(2048) NOT NULL UNIQUE,
    file_size BIGINT NOT NULL DEFAULT 0,
    width INTEGER,
    height INTEGER,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    synced_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_image_name ON public.image (name);

COMMENT ON TABLE public.image IS '图片文件登记表：本地扫描入库的图片文件与元数据';
COMMENT ON COLUMN public.image.id IS '图片标识，由相对路径算出的 UUID';
COMMENT ON COLUMN public.image.name IS '文件名';
COMMENT ON COLUMN public.image.relative_path IS '相对图片根目录的文件路径，全局唯一';
COMMENT ON COLUMN public.image.file_size IS '文件大小（字节）';
COMMENT ON COLUMN public.image.width IS '像素宽度，读不出图片头时为 NULL';
COMMENT ON COLUMN public.image.height IS '像素高度，读不出图片头时为 NULL';
COMMENT ON COLUMN public.image.created_at IS '记录创建时间';
COMMENT ON COLUMN public.image.updated_at IS '记录最后更新时间';
COMMENT ON COLUMN public.image.synced_at IS '最后一次与磁盘同步（扫描比对）的时间';

-- 功能编码必须与代码里的 Permissions 常量一致。幂等：已存在的编码不会被覆盖。
INSERT INTO public.permission (id, code, name, description)
SELECT (SELECT COALESCE(MAX(id), 0) + 1 FROM public.permission),
       'image:list', '图片-查询', '查看图片列表、缩略图和原图'
WHERE NOT EXISTS (SELECT 1 FROM public.permission WHERE code = 'image:list')
ON CONFLICT (code) DO NOTHING;

INSERT INTO public.permission (id, code, name, description)
SELECT (SELECT COALESCE(MAX(id), 0) + 1 FROM public.permission),
       'image:sync', '图片-同步', '扫描图片目录并同步到数据库'
WHERE NOT EXISTS (SELECT 1 FROM public.permission WHERE code = 'image:sync')
ON CONFLICT (code) DO NOTHING;
