package org.rin.history;

import org.rin.auth.AuthService;
import org.rin.auth.AuthUser;
import org.rin.history.dto.ConversationRolloverRequest;
import org.rin.history.dto.ConversationRolloverResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 会话续接接口：上下文接近模型上限时，前端获得用户许可后调用，
 * 自动创建同类型的新会话并带入上一会话摘要。
 */
@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

    @Autowired
    private ConversationRolloverService rolloverService;

    @PostMapping("/rollover")
    public ConversationRolloverResult rollover(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser user,
            @RequestBody ConversationRolloverRequest request) {
        return rolloverService.rollover(user.id(), request);
    }
}
