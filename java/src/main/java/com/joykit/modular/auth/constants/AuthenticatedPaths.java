package com.joykit.modular.auth.constants;

import com.joykit.common.constants.ApiConstants;
import java.util.Set;

/** 登录即可访问、不需要功能权限的接口。 */
public final class AuthenticatedPaths {

    public static final Set<String> PATHS = Set.of(
            ApiConstants.AUTH_ME_PATH,
            ApiConstants.AUTH_LOGOUT_PATH);

    private AuthenticatedPaths() {
    }
}
