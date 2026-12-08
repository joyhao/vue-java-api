package com.joykit.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.joykit.common.constants.AuthConstants;
import com.joykit.common.constants.Permissions;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 代码里的权限编码与 V14 种子数据必须一致：接口上用到的每个编码都要能在库里分配到，
 * 否则除了超级管理员没有人能获得它；种子里的每个编码也要有接口在用，否则是一份没人用的配置。
 */
class PermissionSeedTest {
    private static final String SEED = "/db/migration/V14__rbac_tables_and_seed.sql";
    /** permission 表 CHECK 约束使用的正则 */
    private static final Pattern PERMISSION_CODE = Pattern.compile("^[a-z][a-z0-9_]*(:[a-z][a-z0-9_]*)*$");
    /** role 表 CHECK 约束使用的正则 */
    private static final Pattern ROLE_CODE = Pattern.compile("^[a-z][a-z0-9_]*$");
    private static final Pattern SEEDED_PERMISSION = Pattern.compile("^\\s*\\('([a-z][a-z0-9_:]*)',", Pattern.MULTILINE);

    @Test
    void everyPermissionConstantIsSeededAndValidForTheDatabase() throws IOException {
        String sql = seed();
        Set<String> seeded = new TreeSet<>();
        Matcher matcher = SEEDED_PERMISSION.matcher(sql);
        while (matcher.find()) seeded.add(matcher.group(1));
        Set<String> constants = permissionConstants();

        assertEquals(constants, seeded, "Permissions 常量与 V14 种子数据不一致");
        constants.forEach(code -> assertTrue(PERMISSION_CODE.matcher(code).matches(), "编码不符合数据库约束：" + code));
    }

    @Test
    void superAdminRoleIsSeededUnderAValidCode() throws IOException {
        assertTrue(AuthConstants.SUPER_ADMIN_ROLE.matches(ROLE_CODE.pattern()));
        // 这个角色只能由超级管理员分配出去，所以必须由迁移预先创建好
        assertTrue(seed().contains("VALUES (1000, '" + AuthConstants.SUPER_ADMIN_ROLE + "'"));
    }

    private static Set<String> permissionConstants() {
        Set<String> codes = new TreeSet<>();
        for (Field field : Permissions.class.getDeclaredFields()) {
            if (field.getType() != String.class || !Modifier.isStatic(field.getModifiers())) continue;
            try {
                assertTrue(codes.add((String) field.get(null)), "Permissions 常量里有重复的编码");
            } catch (IllegalAccessException exception) {
                throw new IllegalStateException(exception);
            }
        }
        return codes;
    }

    private static String seed() throws IOException {
        try (var stream = PermissionSeedTest.class.getResourceAsStream(SEED)) {
            assertTrue(stream != null, "找不到迁移脚本 " + SEED);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
