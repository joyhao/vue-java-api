package com.joykit.modular.role.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.joykit.common.constants.AuthConstants;
import com.joykit.common.exception.BusinessException;
import com.joykit.common.exception.DatabaseWrites;
import com.joykit.common.result.DeleteCountVO;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.common.util.Utils;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.authorization.service.AuthorizationService;
import com.joykit.modular.permission.service.PermissionService;
import com.joykit.modular.role.dto.RoleCreateDTO;
import com.joykit.modular.role.dto.RoleQueryDTO;
import com.joykit.modular.role.dto.RoleUpdateDTO;
import com.joykit.modular.role.mapper.RoleMapper;
import com.joykit.modular.role.mapper.RolePermissionMapper;
import com.joykit.modular.role.mapping.RoleMapping;
import com.joykit.modular.role.po.RolePO;
import com.joykit.modular.role.service.RoleService;
import com.joykit.modular.role.vo.RoleVO;
import com.joykit.modular.user.service.UserRoleService;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class RoleServiceImpl implements RoleService {
    private static final int MAX_BATCH_DELETE = 100;
    private static final int MAX_PERMISSIONS_PER_ROLE = 500;

    private final RoleMapper roleMapper;
    private final RolePermissionMapper rolePermissionMapper;
    private final UserRoleService userRoleService;
    private final PermissionService permissionService;
    private final RoleMapping roleMapping;
    private final AuthorizationService authorization;

    @Override
    @Transactional(readOnly = true)
    public Result<PageResult<RoleVO>> findPage(RoleQueryDTO dto) {
        boolean withCount = !Boolean.FALSE.equals(dto.getWithCount());
        int pageIndex = dto.getPageIndex();
        int pageSize = dto.getPageSize();
        var query = new LambdaQueryWrapper<RolePO>();
        if (StringUtils.hasText(dto.getKeyword())) {
            String pattern = Utils.contains(dto.getKeyword());
            query.and(match -> {
                match.apply("code ILIKE {0} ESCAPE '!'", pattern);
                match.or();
                match.apply("name ILIKE {0} ESCAPE '!'", pattern);
            });
        }
        if (dto.getStatus() != null) {
            query.eq(RolePO::getStatus, dto.getStatus());
        }
        query.orderByDesc(RolePO::getId);

        // keyword 和 status 都有值时，MyBatis-Plus 在这里生成等价 SQL：
        // 总数：SELECT COUNT(*) FROM role
        //       WHERE (code ILIKE ? ESCAPE '!' OR name ILIKE ? ESCAPE '!') AND status = ?
        // 分页：SELECT id, code, name, description, status, created_at, updated_at
        //       FROM role
        //       WHERE (code ILIKE ? ESCAPE '!' OR name ILIKE ? ESCAPE '!') AND status = ?
        //       ORDER BY id DESC LIMIT ? OFFSET ?
        // 参数：pattern、pattern、status、pageSize、(pageIndex - 1) * pageSize


        Page<RolePO> p = new Page<>(pageIndex,pageSize, withCount);
        Page<RolePO> page = roleMapper.selectPage(p, query);

        List<RolePO> records = page.getRecords();
        Long total = withCount ? page.getTotal() : null;

        List<RoleVO> roles = roleMapping.poToVo(records);
        PageResult<RoleVO> result = new PageResult<>(total, roles);
        return Result.success(result);
    }

    @Override
    @Transactional(readOnly = true)
    public Result<List<RoleVO>> findAll() {
        LambdaQueryWrapper<RolePO> query = new LambdaQueryWrapper<>();
        query.orderByDesc(RolePO::getId);

        List<RolePO> roles = roleMapper.selectList(query);
        List<RoleVO> roleVOs = roleMapping.poToVo(roles);
        return Result.success(roleVOs);
    }

    @Override
    @Transactional(readOnly = true)
    public Result<RoleVO> findById(long id) {
        return Result.success(roleMapping.poToVo(requireRole(id)));
    }

    @Override
    @Transactional
    public Result<RoleVO> create(RoleCreateDTO dto) {
        RolePO po = roleMapping.createToPo(dto);
        Instant now = Instant.now();
        po.setCreatedAt(now);
        po.setUpdatedAt(now);
        DatabaseWrites.write("角色编码已存在", () -> roleMapper.insert(po));

        RolePO saved = requireRole(po.getId());
        RoleVO roleVO = roleMapping.poToVo(saved);
        return Result.success(roleVO);
    }

    @Override
    @Transactional
    public Result<RoleVO> update(long id, RoleUpdateDTO dto, AuthService.Identity operator) {
        RolePO current = requireRole(id);
        requireMayManage(current, operator);
        RolePO po = roleMapping.updateToPo(dto);
        po.setId(id);
        po.setUpdatedAt(Instant.now());
        if (roleMapper.updateById(po) == 0) throw notFound();
        // 授权查询读取共享数据库；停用状态在下一次权限判断时立即生效。
        return Result.success(roleMapping.poToVo(requireRole(id)));
    }

    @Override
    @Transactional
    public Result<DeleteCountVO> delete(long id, AuthService.Identity operator) {
        RolePO role = requireRole(id);
        requireMayManage(role, operator);
        // user_role 对角色有外键（RESTRICT），先给出明确的原因，不要让数据库报错后再翻译
        if (userRoleService.assignedToAnyRoleIds(List.of(id))) {
            throw new BusinessException(BusinessException.Kind.CONFLICT, "该角色已分配给用户，请先解除分配");
        }
        // role_permission 对角色是级联删除，这里不用手动清理
        int count = roleMapper.deleteById(id);
        return Result.success(new DeleteCountVO(count));
    }

    @Override
    @Transactional
    public Result<DeleteCountVO> deleteBatch(List<Long> ids, AuthService.Identity operator) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_BATCH_DELETE) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "请选择 1 到 " + MAX_BATCH_DELETE + " 个角色");
        }
        ids.forEach(RoleServiceImpl::validateId);
        List<Long> distinctIds = ids.stream().distinct().toList();
        List<RolePO> roles = roleMapper.selectList(new LambdaQueryWrapper<RolePO>().in(RolePO::getId, distinctIds));
        roles.forEach(role -> requireMayManage(role, operator));
        if (userRoleService.assignedToAnyRoleIds(distinctIds)) {
            throw new BusinessException(BusinessException.Kind.CONFLICT, "选中的角色里有已分配给用户的角色，请先解除分配");
        }
        int count = roleMapper.delete(new LambdaQueryWrapper<RolePO>().in(RolePO::getId, distinctIds));
        return Result.success(new DeleteCountVO(count));
    }

    @Override
    @Transactional(readOnly = true)
    public Result<List<String>> findPermissionIds(long roleId) {
        RolePO role = requireRole(roleId);
        return Result.success(toStrings(effectivePermissionIds(role)));
    }

    @Override
    @Transactional
    public Result<List<String>> assignPermissions(long roleId, List<Long> permissionIds, AuthService.Identity operator) {
        RolePO role = requireRole(roleId);
        requireMayManage(role, operator);
        // 超级管理员角色的权限固定是“全部”，在 role_permission 里登记没有意义：直接原样返回，不写库
        if (isSuperAdminRole(role)) {
            return Result.success(toStrings(effectivePermissionIds(role)));
        }

        if (permissionIds == null || permissionIds.size() > MAX_PERMISSIONS_PER_ROLE) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "一个角色最多分配 " + MAX_PERMISSIONS_PER_ROLE + " 个功能");
        }
        permissionIds.forEach(RoleServiceImpl::validateId);
        List<Long> wanted = permissionIds.stream().distinct().sorted().toList();
        if (!wanted.isEmpty()) {
            // 先确认功能都存在，否则外键报错只能给出一句笼统的提示
            if (!permissionService.allIdsExist(wanted)) {
                throw new BusinessException(BusinessException.Kind.CONFLICT, "包含不存在的功能，请刷新后重试");
            }
        }

        // 只写差异：没动的关联不删不插，几十个功能也只是一条 DELETE 加一条 INSERT。
        // 两个管理员同时改同一个角色时，后提交的一方会撞上主键冲突，返回 409 让他刷新后再试。
        Set<Long> current = new HashSet<>(rolePermissionMapper.selectPermissionIds(roleId));
        List<Long> toRemove = current.stream().filter(permissionId -> !wanted.contains(permissionId)).toList();
        List<Long> toAdd = wanted.stream().filter(permissionId -> !current.contains(permissionId)).toList();
        if (!toRemove.isEmpty()) rolePermissionMapper.deleteByPermissionIds(roleId, toRemove);
        if (!toAdd.isEmpty()) DatabaseWrites.write("功能分配冲突，请刷新后重试",
                () -> rolePermissionMapper.insertRolePermissions(roleId, toAdd));
        // 权限映射来自共享数据库，下一次请求即可使用新分配结果，无需重新登录。
        return Result.success(toStrings(wanted));
    }

    /**
     * 角色实际拥有的功能 ID：超级管理员角色固定是全部功能，其它角色以 role_permission 里登记的为准。
     * 查询（回显）和分配都从这里取，保证界面显示的就是鉴权时用的。
     */
    private List<Long> effectivePermissionIds(RolePO role) {
        if (!isSuperAdminRole(role)) return rolePermissionMapper.selectPermissionIds(role.getId());
        return permissionService.findAllIds();
    }

    private static boolean isSuperAdminRole(RolePO role) {
        return AuthConstants.SUPER_ADMIN_ROLE.equals(role.getCode());
    }

    /** 主键是雪花 ID，超出 JavaScript 的安全整数范围，统一按字符串返回 */
    private static List<String> toStrings(List<Long> ids) {
        return ids.stream().map(String::valueOf).toList();
    }

    private void requireMayManage(RolePO role, AuthService.Identity operator) {
        // 第一步：判断被操作的角色是不是超级管理员角色；不是的话，普通管理员也能管理，直接放行
        boolean targetIsSuperAdminRole = isSuperAdminRole(role);
        if (!targetIsSuperAdminRole) return;

        // 第二步：被操作的是超级管理员角色，再看当前登录的人是不是超级管理员；是的话才允许继续
        boolean operatorIsSuperAdmin = authorization.isSuperAdmin(operator.roles());
        if (operatorIsSuperAdmin) return;

        // 第三步：被操作的是超级管理员角色，但当前登录的人不是超级管理员，拒绝
        throw new BusinessException(BusinessException.Kind.FORBIDDEN, "只有超级管理员才能修改超级管理员角色");
    }

    private RolePO requireRole(long id) {
        validateId(id);
        RolePO po = roleMapper.selectById(id);
        if (po == null) throw notFound();
        return po;
    }

    private static void validateId(Long id) {
        if (id == null || id < 1) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "ID 必须是正整数");
        }
    }

    private static BusinessException notFound() {
        return new BusinessException(BusinessException.Kind.NOT_FOUND, "角色不存在或已被删除");
    }
}
