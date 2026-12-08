-- 补齐各表的注释：表级说明 + 列级说明。
-- 本脚本自带全部注释（含早期迁移里写过的），COMMENT ON 是覆盖式的，重复执行安全。
-- 一次执行即可让整个库的注释齐全，不依赖之前哪些脚本执行过。

-- ==================== 用户表 ====================
COMMENT ON TABLE public."user" IS '用户主表：登录账号、资料与状态，按 HASH(id) 分区；账号唯一性由 user_account 映射表保证';

COMMENT ON COLUMN public."user".id IS '用户主键，由应用使用MyBatis-Plus雪花算法生成；数据库不自增';
COMMENT ON COLUMN public."user".name IS '用户昵称/显示名，注册时默认取账号';
COMMENT ON COLUMN public."user".avatar_url IS '头像地址';
COMMENT ON COLUMN public."user".email IS '邮箱';
COMMENT ON COLUMN public."user".phone IS '手机号，全局唯一';
COMMENT ON COLUMN public."user".status IS '账号状态：1 启用，0 停用；停用后禁止登录与刷新';
COMMENT ON COLUMN public."user".created_at IS '创建时间';
COMMENT ON COLUMN public."user".updated_at IS '最后更新时间';
COMMENT ON COLUMN public."user".account IS '登录账号，忽略大小写唯一；NULL 表示尚未配置账号';
COMMENT ON COLUMN public."user".password_hash IS '密码哈希，禁止存储明文密码；NULL 表示尚未配置密码';
COMMENT ON COLUMN public."user".last_login_at IS '最后一次成功登录时间';

-- ==================== 账号映射表 ====================
COMMENT ON TABLE public.user_account IS '登录账号映射：账号忽略大小写全局唯一，关联用户主键';
COMMENT ON COLUMN public.user_account.account_key IS '归一化后的账号（lower(account)），主键保证唯一';
COMMENT ON COLUMN public.user_account.user_id IS '关联 public."user" 的主键；用户删除时级联清理映射';
COMMENT ON COLUMN public.user_account.created_at IS '创建时间';

-- ==================== 视频表 ====================
COMMENT ON TABLE public.video IS '视频文件登记表：本地扫描入库的视频文件与元数据';

COMMENT ON COLUMN public.video.id IS '视频标识，应用生成的 UUID';
COMMENT ON COLUMN public.video.name IS '文件名';
COMMENT ON COLUMN public.video.relative_path IS '相对存储根目录的文件路径，全局唯一';
COMMENT ON COLUMN public.video.file_size IS '文件大小（字节）';
COMMENT ON COLUMN public.video.duration_seconds IS '视频时长（秒），未解析时为 NULL';
COMMENT ON COLUMN public.video.created_at IS '记录创建时间';
COMMENT ON COLUMN public.video.updated_at IS '记录最后更新时间';
COMMENT ON COLUMN public.video.synced_at IS '最后一次与磁盘同步（扫描比对）的时间';

-- ==================== RBAC 表 ====================
-- role / permission / role_permission / user_role 的建表脚本不在本仓库，列结构按实际库补齐
COMMENT ON TABLE public.role IS '角色表：RBAC 的角色定义，主键为应用生成的雪花ID';
COMMENT ON COLUMN public.role.id IS '角色主键，由应用生成雪花ID；数据库不自增';
COMMENT ON COLUMN public.role.code IS '角色编码，全局唯一，程序中据此引用角色';
COMMENT ON COLUMN public.role.name IS '角色显示名称';
COMMENT ON COLUMN public.role.description IS '角色说明';
COMMENT ON COLUMN public.role.status IS '角色状态：1 启用，0 停用';
COMMENT ON COLUMN public.role.created_at IS '创建时间';
COMMENT ON COLUMN public.role.updated_at IS '最后更新时间';

COMMENT ON TABLE public.permission IS '权限表：RBAC 的权限点定义，主键为应用生成的雪花ID';
COMMENT ON COLUMN public.permission.id IS '权限主键，由应用生成雪花ID；数据库不自增';
COMMENT ON COLUMN public.permission.code IS '权限编码，全局唯一，程序中据此判断权限';
COMMENT ON COLUMN public.permission.name IS '权限显示名称';
COMMENT ON COLUMN public.permission.description IS '权限说明';
COMMENT ON COLUMN public.permission.status IS '权限状态：1 启用，0 停用';
COMMENT ON COLUMN public.permission.created_at IS '创建时间';
COMMENT ON COLUMN public.permission.updated_at IS '最后更新时间';

COMMENT ON TABLE public.role_permission IS '角色-权限关联表：角色拥有哪些权限';
COMMENT ON COLUMN public.role_permission.role_id IS '角色主键，关联 role.id';
COMMENT ON COLUMN public.role_permission.permission_id IS '权限主键，关联 permission.id';
COMMENT ON COLUMN public.role_permission.created_at IS '创建时间；(role_id, permission_id) 联合唯一';

COMMENT ON TABLE public.user_role IS '用户-角色关联表：用户被分配了哪些角色';
COMMENT ON COLUMN public.user_role.user_id IS '用户主键，关联 "user".id';
COMMENT ON COLUMN public.user_role.role_id IS '角色主键，关联 role.id';
COMMENT ON COLUMN public.user_role.created_at IS '创建时间；(user_id, role_id) 联合唯一';
