package org.rin.model;

import org.rin.auth.AuthService;
import org.rin.auth.AuthUser;
import org.rin.history.HistoryService;
import org.rin.model.dto.ModelContextView;
import org.rin.model.dto.ModelOptionView;
import org.rin.model.dto.ModelPreferenceRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 普通用户可用的模型接口：查看可选模型、切换自己的默认模型。
 *
 * <p>只返回模型名称等展示信息，服务地址与 API Key 仅管理员可见。</p>
 */
@RestController
@RequestMapping("/api/models")
public class ModelController {

    @Autowired
    private ModelConfigService modelConfigService;

    @Autowired
    private HistoryService historyService;

    @GetMapping
    public List<ModelOptionView> options(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor) {
        return modelConfigService.listOptions(actor.id());
    }

    /**
     * 当前用户所选模型对指定功能的上下文输入上限。
     *
     * <p>切换模型后前端调用本接口，立即刷新数据问答 / 报表的字符数上限；
     * 返回值已按「模型 context_window_chars → 报表专属回退 → 全局回退」解析。</p>
     */
    @GetMapping("/context")
    public ModelContextView context(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @RequestParam(value = "feature", required = false) String feature) {
        String featureType = normalizeFeature(feature);
        ModelRuntime runtime = null;
        try {
            runtime = modelConfigService.resolveForUser(actor.id());
        } catch (RuntimeException ignored) {
            // 没有可用模型时仍返回全局回退上限，避免前端因为刷新失败而无法展示。
        }
        return ModelContextView.builder()
                .modelId(runtime == null ? null : runtime.getModelId())
                .modelKey(runtime == null ? null : runtime.getModelKey())
                .name(runtime == null ? null : runtime.getDisplayName())
                .contextWindowChars(runtime == null ? null : runtime.getContextWindowChars())
                .inputLimit(historyService.contextChars(actor.id(), featureType))
                .warnRatio(historyService.warnRatio())
                .featureType(featureType)
                .build();
    }

    private static String normalizeFeature(String feature) {
        return feature != null && HistoryService.FEATURE_REPORT.equalsIgnoreCase(feature.trim())
                ? HistoryService.FEATURE_REPORT : HistoryService.FEATURE_DATA_QA;
    }

    /**
     * 保存当前用户的模型偏好；返回最新选项列表，前端据此刷新选中状态。
     */
    @PutMapping("/preference")
    public List<ModelOptionView> updatePreference(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @RequestBody(required = false) ModelPreferenceRequest request) {
        return modelConfigService.savePreference(actor, request);
    }
}
