package org.rin.auth.dto;

import lombok.Data;

/**
 * 当前登录用户修改密码请求。
 */
@Data
public class ChangePasswordRequest {

    /**
     * 当前密码，用于确认操作者身份。
     */
    private String oldPassword;

    /**
     * 新密码，长度要求与注册一致（8-64 位）。
     */
    private String newPassword;
}
