package org.rin.admin.dto;

import lombok.Data;

/**
 * 管理员重置指定用户密码请求。
 */
@Data
public class ResetPasswordRequest {

    /**
     * 新密码，长度要求与注册一致（8-64 位）。
     */
    private String newPassword;
}
