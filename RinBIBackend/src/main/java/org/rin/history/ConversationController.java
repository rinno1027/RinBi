package org.rin.history;

import org.rin.auth.AuthService;
import org.rin.auth.AuthUser;
import org.rin.exception.BadRequestException;
import org.rin.history.dto.ConversationIdView;
import org.rin.history.dto.ConversationRolloverRequest;
import org.rin.history.dto.ConversationRolloverResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * 会话辅助接口：从数据库序列分配会话 ID，以及上下文接近模型上限时的会话续接。
 */
@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

    @Autowired
    private ConversationRolloverService rolloverService;

    @Autowired
    private ConversationIdService conversationIdService;

    /**
     * 从 PostgreSQL 序列获取下一个会话 ID。
     *
     * <p>前端首次发送问题或上传报表模板前调用，保证停止、重试等操作
     * 在首轮请求期间也能拿到稳定的 conversationId。</p>
     */
    @PostMapping("/next-id")
    public ConversationIdView nextId(
            @RequestParam(value = "feature", defaultValue = HistoryService.FEATURE_DATA_QA)
            String feature) {
        String normalized = feature == null ? "" : feature.trim().toUpperCase(Locale.ROOT);
        if (!HistoryService.FEATURE_DATA_QA.equals(normalized)
                && !HistoryService.FEATURE_REPORT.equals(normalized)) {
            throw new BadRequestException("feature 仅支持 DATA_QA 或 REPORT");
        }
        return new ConversationIdView(conversationIdService.nextId(normalized));
    }

    @PostMapping("/rollover")
    public ConversationRolloverResult rollover(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser user,
            @RequestBody ConversationRolloverRequest request) {
        return rolloverService.rollover(user.id(), request);
    }
}
