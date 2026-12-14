package com.joykit.modular.permission.service;

import com.joykit.common.result.DeleteCountVO;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.modular.permission.dto.PermissionCreateDTO;
import com.joykit.modular.permission.dto.PermissionQueryDTO;
import com.joykit.modular.permission.dto.PermissionUpdateDTO;
import com.joykit.modular.permission.vo.PermissionVO;
import java.util.List;

public interface PermissionService {
    Result<PageResult<PermissionVO>> findPage(PermissionQueryDTO dto);

    /** 全部功能（含停用的），用于分配界面和菜单展示 */
    Result<List<PermissionVO>> findAll();

    Result<PermissionVO> findById(long id);

    Result<PermissionVO> create(PermissionCreateDTO dto);

    Result<PermissionVO> update(long id, PermissionUpdateDTO dto);

    /** 已分配给角色的功能不能删除 */
    Result<DeleteCountVO> delete(long id);

    Result<DeleteCountVO> deleteBatch(List<Long> ids);

    /** Internal query contract for the role module. */
    boolean allIdsExist(List<Long> ids);

    /** Internal query contract used to materialize the super-admin grant list. */
    List<Long> findAllIds();
}
