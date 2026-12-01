-- 账号映射表：user 按 HASH(id) 分区，无法在 user 上建不含分区键的全局唯一索引。
-- 用独立的不分区小表保存 lower(account) -> user_id 的映射，由主键保证账号忽略大小写全局唯一。
CREATE TABLE public.user_account (
    account_key TEXT PRIMARY KEY,
    user_id BIGINT NOT NULL UNIQUE REFERENCES public."user"(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE public.user_account IS '登录账号映射：账号忽略大小写全局唯一，关联用户主键';
COMMENT ON COLUMN public.user_account.account_key IS '归一化后的账号（lower(account)），主键保证唯一';
COMMENT ON COLUMN public.user_account.user_id IS '关联 public."user" 的主键；用户删除时级联清理映射';

-- 回填已有账号
INSERT INTO public.user_account (account_key, user_id)
SELECT lower(account), id FROM public."user" WHERE account IS NOT NULL;
