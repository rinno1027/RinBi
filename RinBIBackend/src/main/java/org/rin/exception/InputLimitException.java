package org.rin.exception;

/**
 * 智能报表会话的模型输入已达上限。
 *
 * <p>与普通参数错误区分开，前端据此引导用户创建续接会话（自动复用报表模板并带入摘要）。</p>
 */
public class InputLimitException extends RuntimeException {

    public InputLimitException(String message) {
        super(message);
    }
}
