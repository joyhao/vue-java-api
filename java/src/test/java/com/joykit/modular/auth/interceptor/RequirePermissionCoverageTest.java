package com.joykit.modular.auth.interceptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.joykit.common.constants.ApiConstants;
import com.joykit.common.constants.Permissions;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;

/**
 * 默认拒绝的兜底：每个接口都必须显式声明权限，否则拦截器会对所有人关闭它。
 * 新增控制器或接口时如果忘了写 @RequirePermission，这里会先失败。
 */
class RequirePermissionCoverageTest {
    @Test
    void everyEndpointDeclaresAValidPermission() throws Exception {
        Set<String> constants = permissionConstants();
        Set<String> used = new TreeSet<>();
        Set<String> outsideApi = new TreeSet<>();
        int endpoints = 0;

        for (Class<?> controller : controllers()) {
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            for (var method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) continue;
                String endpoint = controller.getSimpleName() + "#" + method.getName();
                // 类上和方法上的路径都可能出现多个，逐一检查
                for (String prefix : paths(base)) {
                    for (String suffix : paths(mapping)) {
                        String path = ("/" + prefix + "/" + suffix).replaceAll("/+", "/");
                        endpoints++;
                        if (!path.startsWith(ApiConstants.API_PREFIX + "/")) {
                            // 不在 /api/ 下的接口不经过登录拦截器，等于对匿名开放，只能有框架的错误页
                            outsideApi.add(controller.getSimpleName());
                            continue;
                        }
                        if (!AuthInterceptor.requiresPermission(path)) continue;
                        String[] required = AuthInterceptor.requiredPermission(handler(controller, method));
                        assertNotNull(required, "接口没有声明所需权限：" + endpoint + " " + path);
                        assertTrue(required.length > 0, "接口声明了空的权限列表：" + endpoint + " " + path);
                        for (String permission : required) {
                            assertTrue(constants.contains(permission),
                                    "接口用到的权限编码不是 Permissions 常量（很可能写错了）：" + permission);
                            used.add(permission);
                        }
                    }
                }
            }
        }

        assertFalse(endpoints == 0, "没有扫描到任何接口");
        assertEquals(Set.of("ApiErrorController"), outsideApi, "出现了 /api 之外的接口，它不经过登录校验");
        // 没有任何接口使用的权限编码不该留在库里：分配了也没有效果
        assertEquals(constants, used, "有些权限编码没有任何接口在用");
    }

    private static String[] paths(RequestMapping mapping) {
        return mapping == null || mapping.path().length == 0 ? new String[] {""} : mapping.path();
    }

    /** 控制器的依赖全部换成 mock：这里只读注解，不执行任何业务逻辑 */
    private static HandlerMethod handler(Class<?> controller, java.lang.reflect.Method method) throws Exception {
        Constructor<?> constructor = controller.getDeclaredConstructors()[0];
        Object[] arguments = Arrays.stream(constructor.getParameterTypes()).map(type -> mock(type)).toArray();
        constructor.setAccessible(true);
        return new HandlerMethod(constructor.newInstance(arguments), method);
    }

    private static Set<Class<?>> controllers() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        Set<Class<?>> controllers = new TreeSet<>((a, b) -> a.getName().compareTo(b.getName()));
        for (BeanDefinition definition : scanner.findCandidateComponents("com.joykit")) {
            Class<?> type = Class.forName(definition.getBeanClassName());
            // 其它测试里的内嵌控制器不参与统计
            if (!type.isMemberClass()) controllers.add(type);
        }
        return controllers;
    }

    private static Set<String> permissionConstants() {
        Set<String> codes = new TreeSet<>();
        for (Field field : Permissions.class.getDeclaredFields()) {
            if (field.getType() == String.class && Modifier.isStatic(field.getModifiers())) {
                try {
                    codes.add((String) field.get(null));
                } catch (IllegalAccessException exception) {
                    throw new IllegalStateException(exception);
                }
            }
        }
        return codes;
    }
}
