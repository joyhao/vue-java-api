package com.joykit.modular.role.service;

import com.joykit.modular.role.vo.RoleVO;
import java.util.List;

/** Read-only role lookup contract for other business modules. */
public interface RoleDirectory {
    List<RoleVO> findByIds(List<Long> ids);
}
