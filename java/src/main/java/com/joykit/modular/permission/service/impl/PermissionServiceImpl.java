package com.joykit.modular.permission.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.joykit.common.exception.BusinessException;
import com.joykit.common.exception.DatabaseWrites;
import com.joykit.common.result.DeleteCountVO;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.common.util.LikePatterns;
import com.joykit.modular.auth.service.PermissionCatalog;
import com.joykit.modular.permission.dto.PermissionCreateDTO;
import com.joykit.modular.permission.dto.PermissionQueryDTO;
import com.joykit.modular.permission.dto.PermissionUpdateDTO;
import com.joykit.modular.permission.mapper.PermissionMapper;
import com.joykit.modular.permission.mapping.PermissionMapping;
import com.joykit.modular.permission.po.PermissionPO;
import com.joykit.modular.permission.service.PermissionService;
import com.joykit.modular.permission.vo.PermissionVO;
import com.joykit.modular.role.mapper.RolePermissionMapper;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class PermissionServiceImpl implements PermissionService {
    private static final int MAX_BATCH_DELETE = 100;

    private final PermissionMapper permissionMapper;
    private final RolePermissionMapper rolePermissionMapper;
    private final PermissionMapping permissionMapping;
    private final PermissionCatalog catalog;

    @Override
    @Transactional(readOnly = true)
    public Result<PageResult<PermissionVO>> findPage(PermissionQueryDTO dto) {
        boolean withCount = !Boolean.FALSE.equals(dto.getWithCount());
        var query = new LambdaQueryWrapper<PermissionPO>();
        if (StringUtils.hasText(dto.getKeyword())) {
            String pattern = LikePatterns.contains(dto.getKeyword());
            query.and(match -> match.apply("code ILIKE {0} ESCAPE '!'", pattern)
                    .or().apply("name ILIKE {0} ESCAPE '!'", pattern));
        }
        if (dto.getStatus() != null) query.eq(PermissionPO::getStatus, dto.getStatus());
        query.orderByDesc(PermissionPO::getId);

        Page<PermissionPO> page = permissionMapper.selectPage(
                new Page<>(dto.getPageIndex(), dto.getPageSize(), withCount), query);
        return Result.success(new PageResult<>(withCount ? page.getTotal() : null,
                permissionMapping.poToVo(page.getRecords())));
    }

    @Override
    @Transactional(readOnly = true)
    public Result<List<PermissionVO>> findAll() {
        List<PermissionPO> permissions = permissionMapper.selectList(
                new LambdaQueryWrapper<PermissionPO>().orderByAsc(PermissionPO::getCode));
        return Result.success(permissionMapping.poToVo(permissions));
    }

    @Override
    @Transactional(readOnly = true)
    public Result<PermissionVO> findById(long id) {
        return Result.success(permissionMapping.poToVo(requirePermission(id)));
    }

    @Override
    @Transactional
    public Result<PermissionVO> create(PermissionCreateDTO dto) {
        PermissionPO po = permissionMapping.createToPo(dto);
        Instant now = Instant.now();
        po.setCreatedAt(now);
        po.setUpdatedAt(now);
        DatabaseWrites.write("权限编码已存在", () -> permissionMapper.insert(po));
        return Result.success(permissionMapping.poToVo(requirePermission(po.getId())));
    }

    @Override
    @Transactional
    public Result<PermissionVO> update(long id, PermissionUpdateDTO dto) {
        PermissionPO current = requirePermission(id);
        PermissionPO po = permissionMapping.updateToPo(dto);
        po.setId(id);
        po.setUpdatedAt(Instant.now());
        if (permissionMapper.updateById(po) == 0) throw notFound();
        // 停用的功能对所有角色立即失效：状态变了才刷新权限缓存，改名称、描述不用
        if (!dto.status().equals(current.getStatus())) catalog.refreshAfterCommit();
        return Result.success(permissionMapping.poToVo(requirePermission(id)));
    }

    @Override
    @Transactional
    public Result<DeleteCountVO> delete(long id) {
        requirePermission(id);
        // role_permission 对功能有外键（RESTRICT），先给出明确的原因，不要让数据库报错后再翻译
        if (rolePermissionMapper.countByPermissionId(id) > 0) {
            throw new BusinessException(BusinessException.Kind.CONFLICT, "该功能已分配给角色，请先解除分配");
        }
        int count = permissionMapper.deleteById(id);
        catalog.refreshAfterCommit();
        return Result.success(new DeleteCountVO(count));
    }

    @Override
    @Transactional
    public Result<DeleteCountVO> deleteBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_BATCH_DELETE) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "请选择 1 到 " + MAX_BATCH_DELETE + " 个功能");
        }
        ids.forEach(PermissionServiceImpl::validateId);
        List<Long> distinctIds = ids.stream().distinct().toList();
        if (rolePermissionMapper.countByPermissionIds(distinctIds) > 0) {
            throw new BusinessException(BusinessException.Kind.CONFLICT, "选中的功能里有已分配给角色的功能，请先解除分配");
        }
        int count = permissionMapper.delete(new LambdaQueryWrapper<PermissionPO>().in(PermissionPO::getId, distinctIds));
        catalog.refreshAfterCommit();
        return Result.success(new DeleteCountVO(count));
    }

    private PermissionPO requirePermission(long id) {
        validateId(id);
        PermissionPO po = permissionMapper.selectById(id);
        if (po == null) throw notFound();
        return po;
    }

    private static void validateId(Long id) {
        if (id == null || id < 1) {
            throw new BusinessException(BusinessException.Kind.VALIDATION, "ID 必须是正整数");
        }
    }

    private static BusinessException notFound() {
        return new BusinessException(BusinessException.Kind.NOT_FOUND, "功能不存在或已被删除");
    }
}
