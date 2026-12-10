package com.joykit.modular.auth.constants;

import com.joykit.common.constants.ApiConstants;
import java.util.Set;

/** 匿名接口：不需要登录。 */
public final class AnonymousPaths {

    public static final Set<String> PATHS = Set.of(
            ApiConstants.AUTH_LOGIN_PATH,
            ApiConstants.AUTH_REGISTER_PATH,
            ApiConstants.AUTH_REFRESH_PATH);

    private AnonymousPaths() {
    }
}
