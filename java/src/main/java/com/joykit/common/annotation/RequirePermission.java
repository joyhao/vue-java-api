package com.joykit.common.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明访问这个接口需要的功能权限编码（对应 permission.code，例如 "user:list"）。
 *
 * <p>标在 Controller 类上表示其中所有接口都需要这个权限；方法上的声明优先于类上的。
 * /api/** 下除了登录、注册、刷新这几个匿名接口，每个接口都必须有这个声明，否则一律返回 403。
 * 新增接口时漏写不会变成“谁都能访问”，而是谁都访问不了。
 *
 * <p>写多个编码表示“拥有其中任意一个即可”，只用于这种情形：某个操作的完成依赖另一份数据，
 * 而持有该操作权限的人理应能看到这份数据。例如“分配角色”需要角色列表，否则弹窗打不开。
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequirePermission {

    /**
     * 所需的功能权限编码；多个时任选其一。
     */
    String[] value();
}
