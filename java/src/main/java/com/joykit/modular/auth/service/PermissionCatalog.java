package com.joykit.modular.auth.service;

import com.joykit.common.constants.AuthConstants;
import com.joykit.modular.auth.mapper.AuthMapper;
import com.joykit.modular.role.mapper.RoleMapper;
import com.joykit.modular.role.po.RolePermissionCodePO;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 角色 → 功能权限的本地缓存，鉴权时用。
 *
 * <p>访问令牌里只带角色编码，权限集合从这里查，所以每次请求鉴权不访问数据库也不访问 Redis。
 * role_permission 是一张很小的表，整表加载一次只需一条 SQL；快照是不可变对象，读不加锁。
 *
 * <p>生效时机：
 * - 本机改了角色的权限、或停用了角色/功能：事务提交后立刻重新加载；
 * - 其它实例上的改动：最迟 {@link AuthConstants#PERMISSION_CACHE_TTL} 之后生效；
 * - 数据库不可用：沿用上一次的快照；从未加载成功过则全部拒绝（授权宁可拒绝，不可放行）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PermissionCatalog {
    private static final Duration TTL = AuthConstants.PERMISSION_CACHE_TTL;
    /** 加载失败后隔多久再试，避免数据库不可用时每个请求都去查一次 */
    private static final Duration RETRY_DELAY = Duration.ofSeconds(1);

    private final RoleMapper roleMapper;
    private final AtomicBoolean refreshing = new AtomicBoolean();
    private volatile Map<String, Set<String>> granted = Map.of();
    private volatile Instant expiresAt = Instant.EPOCH;

    /** 启动时先加载一次，否则应用刚起来的那段时间所有请求都会因为快照为空被拒绝 */
    @PostConstruct
    void warmUp() {
        refresh();
    }

    /** 超级管理员角色拥有全部权限，不依赖它在 role_permission 里登记了什么 */
    public boolean isSuperAdmin(AuthService.Identity user) {
        return user != null && user.roles().contains(AuthConstants.SUPER_ADMIN_ROLE);
    }

    /** 用户是否拥有某个功能权限：拥有它的任一角色即可 */
    public boolean granted(AuthService.Identity user, String permission) {
        if (isSuperAdmin(user)) return true;
        if (user == null || permission == null || permission.isBlank()) return false;
        Map<String, Set<String>> snapshot = current();
        for (String role : user.roles()) {
            Set<String> codes = snapshot.get(role);
            if (codes != null && codes.contains(permission)) return true;
        }
        return false;
    }

    /** 拥有其中任意一个权限即可通过；一个都没有则拒绝 */
    public boolean grantedAny(AuthService.Identity user, String... permissions) {
        if (permissions == null) return false;
        for (String permission : permissions) {
            if (granted(user, permission)) return true;
        }
        return false;
    }

    /**
     * 用户实际拥有的权限编码，放进登录响应和 /auth/me，前端据此决定显示哪些菜单和按钮。
     * 这只是展示用途：真正的校验永远以后端的 granted 为准，前端隐藏不等于没有权限。
     */
    public SortedSet<String> permissionsOf(AuthService.Identity user) {
        SortedSet<String> codes = new TreeSet<>();
        if (user == null) return codes;
        Map<String, Set<String>> snapshot = current();
        if (isSuperAdmin(user)) {
            snapshot.values().forEach(codes::addAll);
            return codes;
        }
        for (String role : user.roles()) {
            Set<String> grantedByRole = snapshot.get(role);
            if (grantedByRole != null) codes.addAll(grantedByRole);
        }
        return codes;
    }

    /** 强制重新加载：本机修改了权限数据后调用，不受 TTL 限制 */
    public void refreshNow() {
        expiresAt = Instant.EPOCH;
        refresh();
    }

    /**
     * 当前事务提交后重新加载。写在事务提交前重新加载会读到别的连接还看不到的数据，
     * 事务回滚时缓存还会留下一份不存在的权限；没有事务时立即加载。
     */
    public void refreshAfterCommit() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            refreshNow();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                refreshNow();
            }
        });
    }

    private Map<String, Set<String>> current() {
        if (Instant.now().isBefore(expiresAt)) return granted;
        refresh();
        return granted;
    }

    /** 过期后重新加载。同一时刻只有一个线程查库，其余线程不等待、直接用旧快照 */
    private void refresh() {
        if (!refreshing.compareAndSet(false, true)) return;
        try {
            synchronized (this) {
                if (Instant.now().isBefore(expiresAt)) return;
                granted = load();
                expiresAt = Instant.now().plus(TTL);
            }
        } catch (DataAccessException exception) {
            expiresAt = Instant.now().plus(RETRY_DELAY);
            log.warn("权限缓存加载失败，暂时沿用上一次的数据", exception);
        } finally {
            refreshing.set(false);
        }
    }

    private Map<String, Set<String>> load() {
        Map<String, Set<String>> loaded = new HashMap<>();
        for (RolePermissionCodePO row : roleMapper.selectRolePermissionCodes()) {
            loaded.computeIfAbsent(row.getRoleCode(), key -> new HashSet<>()).add(row.getPermissionCode());
        }
        Map<String, Set<String>> snapshot = new HashMap<>(loaded.size());
        loaded.forEach((role, codes) -> snapshot.put(role, Set.copyOf(codes)));
        return Map.copyOf(snapshot);
    }
}
