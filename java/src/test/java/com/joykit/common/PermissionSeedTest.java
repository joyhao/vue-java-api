package com.joykit.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.joykit.common.constants.AuthConstants;
import com.joykit.common.constants.Permissions;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * 代码里的权限编码与迁移脚本的种子数据必须一致：接口上用到的每个编码都要能在库里分配到，
 * 否则除了超级管理员没有人能获得它；种子里的每个编码也要有接口在用，否则是一份没人用的配置。
 */
class PermissionSeedTest {
    private static final String SEED = "/db/migration/V14__rbac_tables_and_seed.sql";
    /** 全部迁移脚本：V14 之后新增的功能编码写在各自的脚本里，已执行过的迁移不能再改 */
    private static final String MIGRATIONS = "classpath*:db/migration/V*.sql";
    /** permission 表 CHECK 约束使用的正则 */
    private static final Pattern PERMISSION_CODE = Pattern.compile("^[a-z][a-z0-9_]*(:[a-z][a-z0-9_]*)*$");
    /** role 表 CHECK 约束使用的正则 */
    private static final Pattern ROLE_CODE = Pattern.compile("^[a-z][a-z0-9_]*$");
    /** 种子数据里的功能编码：V14 的 VALUES 行，以及后续迁移里单独插入的一行 */
    private static final Pattern SEEDED_PERMISSION =
            Pattern.compile("^\\s*\\(?\\s*'([a-z][a-z0-9_:]*)',\\s*'", Pattern.MULTILINE);
    /** 模块下线时迁移会删掉它的功能编码，例如 HTTP 上传下线时的 file:manage */
    private static final Pattern REMOVED_PERMISSION = Pattern.compile(
            "^\\s*DELETE FROM public\\.permission\\b[^;]*?'([a-z][a-z0-9_:]*)'", Pattern.MULTILINE);
    private static final Pattern VERSION = Pattern.compile("V(\\d+)__");

    @Test
    void everyPermissionConstantIsSeededAndValidForTheDatabase() throws IOException {
        Set<String> seeded = new TreeSet<>();
        for (Resource resource : migrations()) {
            try (var stream = resource.getInputStream()) {
                String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                Matcher inserts = SEEDED_PERMISSION.matcher(sql);
                while (inserts.find()) seeded.add(inserts.group(1));
                // 删除过的编码等于没有种下，按脚本的先后顺序处理
                Matcher removals = REMOVED_PERMISSION.matcher(sql);
                while (removals.find()) seeded.remove(removals.group(1));
            }
        }
        Set<String> constants = permissionConstants();

        assertEquals(constants, seeded, "Permissions 常量与迁移脚本的种子数据不一致");
        constants.forEach(code -> assertTrue(PERMISSION_CODE.matcher(code).matches(), "编码不符合数据库约束：" + code));
    }

    @Test
    void superAdminRoleIsSeededUnderAValidCode() throws IOException {
        assertTrue(AuthConstants.SUPER_ADMIN_ROLE.matches(ROLE_CODE.pattern()));
        // 这个角色只能由超级管理员分配出去，所以必须由迁移预先创建好
        assertTrue(seed().contains("VALUES (1000, '" + AuthConstants.SUPER_ADMIN_ROLE + "'"));
    }

    /** 全部迁移脚本，按版本号从小到大排列：同一编码先插入后删除时，结果取决于先后顺序 */
    private static List<Resource> migrations() throws IOException {
        List<Resource> resources = new ArrayList<>(
                Arrays.asList(new PathMatchingResourcePatternResolver().getResources(MIGRATIONS)));
        resources.sort(Comparator.comparingInt(resource -> {
            Matcher matcher = VERSION.matcher(resource.getFilename());
            assertTrue(matcher.find(), "迁移脚本文件名不符合 V<版本>__<说明>.sql：" + resource.getFilename());
            return Integer.parseInt(matcher.group(1));
        }));
        return resources;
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
