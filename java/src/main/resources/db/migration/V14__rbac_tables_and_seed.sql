-- 角色 / 功能（权限点）/ 角色-功能 / 用户-角色。
--
-- 这四张表在已有的库里早就存在，只是建表语句之前不在仓库里。下面用 IF NOT EXISTS 补齐，
-- 已有这些表的库执行时不会报错，也不会改动现有数据。
--
-- 已知差异：线上库的 user_role / user_account 上各挂着 16 条指向各分区（user_p0..user_p15）的外键，
-- 看似冗余，实际上不是：外键引用分区表时，PG 会在每个分区上自动生成父约束的克隆
-- （conparentid 指回父约束，随父约束增删、无法单独 DROP），级联删除由父外键统一执行。
-- 应用删除用户依赖这两条父外键的 CASCADE（代码不手动清理 user_role / user_account），
-- 不要试图删掉这些分区外键：PG 17 只能连带失去父外键，等于放弃数据库级完整性。
-- 若增删分区，克隆由 PG 自动维护，无需手工处理；"分区外键只可删父约束（ONLY 语法）"
-- 从 PG 18 起才支持，升级后如确需解绑再评估。

CREATE TABLE IF NOT EXISTS public.role (
    id BIGINT PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE CHECK (code ~ '^[a-z][a-z0-9_]*$'),
    name VARCHAR(100) NOT NULL CHECK (char_length(btrim(name)) > 0),
    description TEXT,
    status SMALLINT NOT NULL DEFAULT 1 CHECK (status IN (0, 1)),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS public.permission (
    id BIGINT PRIMARY KEY,
    code VARCHAR(128) NOT NULL UNIQUE CHECK (code ~ '^[a-z][a-z0-9_]*(:[a-z][a-z0-9_]*)*$'),
    name VARCHAR(100) NOT NULL CHECK (char_length(btrim(name)) > 0),
    description TEXT,
    status SMALLINT NOT NULL DEFAULT 1 CHECK (status IN (0, 1)),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS public.role_permission (
    role_id BIGINT NOT NULL REFERENCES public.role(id) ON DELETE CASCADE,
    permission_id BIGINT NOT NULL REFERENCES public.permission(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (role_id, permission_id)
);

CREATE TABLE IF NOT EXISTS public.user_role (
    user_id BIGINT NOT NULL REFERENCES public."user"(id) ON DELETE CASCADE,
    role_id BIGINT NOT NULL REFERENCES public.role(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, role_id)
);

CREATE INDEX IF NOT EXISTS role_permission_permission_id_idx ON public.role_permission (permission_id);
CREATE INDEX IF NOT EXISTS user_role_role_id_idx ON public.user_role (role_id);

-- ==================== 种子数据 ====================
-- 功能编码必须与代码里的 Permissions 常量一一对应（接口上用 @RequirePermission 引用）。
-- 幂等：已存在的编码不会被覆盖。按编码排序生成主键，重复执行结果一致。
-- 注意：四张表都是空的时候，除了超级管理员没有人能访问任何接口，所以这份种子必须执行。
INSERT INTO public.permission (id, code, name, description)
SELECT 1000 + row_number() OVER (ORDER BY code), code, name, description
FROM (VALUES
    ('permission:create', '功能-新增', '新增功能（权限点）'),
    ('permission:delete', '功能-删除', '删除功能，含批量删除'),
    ('permission:list',   '功能-查询', '分页与详情查看功能'),
    ('permission:update', '功能-修改', '修改功能名称、描述和状态'),
    ('role:assign',       '角色-分配权限', '为角色分配功能权限'),
    ('role:create',       '角色-新增', '新增角色'),
    ('role:delete',       '角色-删除', '删除角色，含批量删除'),
    ('role:list',         '角色-查询', '分页与详情查看角色'),
    ('role:update',       '角色-修改', '修改角色名称、描述和状态'),
    ('user:assign',       '用户-分配角色', '为用户分配角色'),
    ('user:create',       '用户-新增', '新增用户资料'),
    ('user:delete',       '用户-删除', '删除用户，含批量删除'),
    ('user:list',         '用户-查询', '分页与详情查看用户'),
    ('user:update',       '用户-修改', '修改用户资料与状态'),
    ('video:list',        '视频-查询', '查看视频列表、缩略图和时长'),
    ('video:sync',        '视频-同步', '扫描视频目录并同步到数据库')
) AS seed(code, name, description)
ON CONFLICT (code) DO NOTHING;

-- 超级管理员角色：鉴权时直接放行，不依赖 role_permission 里登记了什么。
-- 只有超级管理员能把这个角色分配出去，所以它必须由这份脚本预先创建好。
INSERT INTO public.role (id, code, name, description)
VALUES (1000, 'super_admin', '超级管理员', '拥有全部权限；只有超级管理员能分配或修改这个角色')
ON CONFLICT (code) DO NOTHING;

-- ==================== 指定第一个超级管理员 ====================
-- 上面的种子执行后仍然没有人拥有任何权限。把下面的 <账号> 换成你的登录账号再执行一次即可：
--
-- INSERT INTO public.user_role (user_id, role_id)
-- SELECT u.id, r.id FROM public."user" u CROSS JOIN public.role r
-- WHERE u.account = '<账号>' AND r.code = 'super_admin'
-- ON CONFLICT DO NOTHING;
