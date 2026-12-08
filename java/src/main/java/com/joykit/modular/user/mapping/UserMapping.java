package com.joykit.modular.user.mapping;

import com.joykit.modular.user.dto.UserCreateDTO;
import com.joykit.modular.user.dto.UserSaveDTO;
import com.joykit.modular.user.po.UserPO;
import com.joykit.modular.user.vo.UserVO;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class UserMapping {
    /** 修改资料：不涉及账号和密码，所以这里永远不会设置它们 */
    public UserPO dtoToPo(UserSaveDTO dto) {
        UserPO po = new UserPO();
        fillProfile(po, dto);
        return po;
    }

    /** 后台新增：带上登录账号；密码哈希由 service 在事务外算好后再放进去 */
    public UserPO createToPo(UserCreateDTO dto) {
        UserPO po = dtoToPo(dto);
        po.setAccount(dto.getAccount().trim());
        return po;
    }

    private static void fillProfile(UserPO po, UserSaveDTO dto) {
        po.setName(dto.getName().trim());
        po.setAvatarUrl(trim(dto.getAvatarUrl()));
        po.setEmail(trim(dto.getEmail()));
        po.setPhone(trim(dto.getPhone()));
        po.setStatus(dto.getStatus());
    }

    public UserVO poToVo(UserPO po) {
        UserVO vo = new UserVO();
        vo.setId(po.getId());
        vo.setAccount(po.getAccount());
        vo.setName(po.getName());
        vo.setAvatarUrl(po.getAvatarUrl());
        vo.setEmail(po.getEmail());
        vo.setPhone(po.getPhone());
        vo.setStatus(po.getStatus());
        vo.setCreatedAt(po.getCreatedAt());
        vo.setUpdatedAt(po.getUpdatedAt());
        return vo;
    }

    public List<UserVO> poToVo(List<UserPO> users) {
        return users.stream().map(this::poToVo).toList();
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
