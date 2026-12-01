package org.rin.model;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.rin.auth.AuthUser;
import org.rin.auth.entity.SysUser;
import org.rin.auth.mapper.SysUserMapper;
import org.rin.exception.BadRequestException;
import org.rin.exception.ForbiddenException;
import org.rin.exception.NotFoundException;
import org.rin.exception.UnauthorizedException;
import org.rin.model.dto.AdminModelView;
import org.rin.model.dto.ModelConfigRequest;
import org.rin.model.dto.ModelOptionView;
import org.rin.model.dto.ModelPreferenceRequest;
import org.rin.model.entity.LlmModelConfig;
import org.rin.model.mapper.LlmModelConfigMapper;
import org.rin.security.SecretCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 模型配置的读取、用户偏好与管理员维护。
 *
 * <p>模型地址、模型名与 API Key 保存在 llm_model 表，接口密钥使用
 * {@link SecretCipher} 加密；每个用户通过 sys_user.llm_model_id 选择模型，
 * 为空时使用全局默认模型。</p>
 *
 * <p>{@link ModelRuntime} 按 id 缓存在内存中，配置更新后立即失效，
 * 保证管理员修改后下一次对话即生效。</p>
 */
@Service
public class ModelConfigService {

    private static final Logger log = LoggerFactory.getLogger(ModelConfigService.class);

    private static final Pattern MODEL_KEY_PATTERN =
            Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final int MAX_TIMEOUT_SECONDS = 3600;
    private static final int MAX_TOKENS_LIMIT = 1_000_000;
    private static final int MAX_CONTEXT_WINDOW_CHARS = 10_000_000;
    private static final int MAX_POOL_SIZE = 1000;
    private static final int MAX_POOL_SECONDS = 86400;

    @Autowired
    private LlmModelConfigMapper modelMapper;

    @Autowired
    private SysUserMapper userMapper;

    @Autowired
    private SecretCipher secretCipher;

    private final Map<Long, ModelRuntime> runtimeCache = new ConcurrentHashMap<>();

    /**
     * 每个模型一把锁：模型配置是延迟加载的，并发请求同时命中未缓存模型时，
     * 只允许一个线程真正创建 ModelRuntime（及其 Apache 连接池），其余线程复用结果，
     * 避免重复创建导致连接池对象无法回收。
     */
    private final Map<Long, Object> runtimeLocks = new ConcurrentHashMap<>();

    /**
     * 解析当前用户本次请求应使用的模型：用户偏好 → 全局默认 → 第一个启用模型。
     *
     * @return 未配置任何可用模型时返回 {@code null}，由调用方决定报错或使用兜底模型
     */
    public ModelRuntime resolveForUser(Long userId) {
        LlmModelConfig row = null;
        if (userId != null) {
            SysUser user = userMapper.selectById(userId);
            if (user != null && user.getLlmModelId() != null) {
                row = modelMapper.selectById(user.getLlmModelId());
                if (row != null && !Boolean.TRUE.equals(row.getEnabled())) {
                    // 管理员停用了该模型：回退到默认模型，避免用户一直报错。
                    row = null;
                }
            }
        }
        if (row == null) {
            row = modelMapper.selectPreferredEnabled();
        }
        return row == null ? null : runtime(row);
    }

    /**
     * 用户可选择的模型列表（仅启用中），并标记当前生效项。
     */
    public List<ModelOptionView> listOptions(Long userId) {
        Long selected = resolveSelectedId(userId);
        List<LlmModelConfig> rows = modelMapper.selectEnabledOrdered();
        List<ModelOptionView> options = new ArrayList<>(rows.size());
        for (LlmModelConfig row : rows) {
            options.add(ModelOptionView.from(row, Objects.equals(row.getId(), selected)));
        }
        return options;
    }

    /**
     * 保存用户偏好模型；{@code modelId} 为空表示跟随全局默认模型。
     */
    @Transactional
    public List<ModelOptionView> savePreference(AuthUser actor, ModelPreferenceRequest request) {
        if (actor == null || actor.id() == null) {
            throw new UnauthorizedException("请先登录");
        }
        Long modelId = request == null ? null : request.getModelId();
        if (modelId != null) {
            LlmModelConfig model = modelMapper.selectById(modelId);
            if (model == null || !Boolean.TRUE.equals(model.getEnabled())) {
                throw new BadRequestException("模型不存在或已停用: " + modelId);
            }
        }
        LambdaUpdateWrapper<SysUser> update = new LambdaUpdateWrapper<>();
        update.eq(SysUser::getId, actor.id()).set(SysUser::getLlmModelId, modelId);
        userMapper.update(null, update);
        return listOptions(actor.id());
    }

    /**
     * 管理员：全部模型配置（含停用），默认模型置顶。
     */
    public List<AdminModelView> listModels(AuthUser actor) {
        requireAdmin(actor);
        List<AdminModelView> views = new ArrayList<>();
        for (LlmModelConfig row : modelMapper.selectAllOrdered()) {
            views.add(AdminModelView.from(row));
        }
        return views;
    }

    /**
     * 管理员：新增模型；第一个模型自动成为默认模型。
     */
    @Transactional
    public AdminModelView createModel(AuthUser actor, ModelConfigRequest request) {
        requireAdmin(actor);
        if (request == null) {
            throw new BadRequestException("模型配置不能为空");
        }
        String modelKey = normalizeAndValidate(request);
        if (modelMapper.selectByKey(modelKey) != null) {
            throw new BadRequestException("已存在模型标识: " + modelKey);
        }
        boolean firstModel = modelMapper.selectCount(null) == 0;
        boolean defaultModel = firstModel || Boolean.TRUE.equals(request.getDefaultModel());

        LocalDateTime now = LocalDateTime.now();
        LlmModelConfig row = new LlmModelConfig();
        row.setModelKey(modelKey);
        applyConfig(row, request);
        row.setApiKey(StringUtils.hasText(request.getApiKey())
                ? secretCipher.encrypt(request.getApiKey().trim()) : "");
        row.setDefaultModel(defaultModel);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        if (defaultModel) {
            clearDefaultExcept(null);
        }
        try {
            modelMapper.insert(row);
        } catch (DuplicateKeyException e) {
            log.warn("模型标识重复，创建失败: key={}", modelKey, e);
            throw new BadRequestException("已存在模型标识: " + modelKey);
        }
        invalidate(row.getId());
        log.info("新增模型配置: key={}, default={}", modelKey, defaultModel);
        return AdminModelView.from(requireModel(row.getId()));
    }

    /**
     * 管理员：修改模型；{@code apiKey} 留空表示保留原密钥。
     */
    @Transactional
    public AdminModelView updateModel(AuthUser actor, Long modelId, ModelConfigRequest request) {
        requireAdmin(actor);
        LlmModelConfig existing = requireModel(modelId);
        if (request == null) {
            throw new BadRequestException("模型配置不能为空");
        }
        String modelKey = normalizeAndValidate(request);
        LlmModelConfig sameKey = modelMapper.selectByKey(modelKey);
        if (sameKey != null && !Objects.equals(sameKey.getId(), modelId)) {
            throw new BadRequestException("已存在模型标识: " + modelKey);
        }

        boolean defaultModel = Boolean.TRUE.equals(request.getDefaultModel())
                || Boolean.TRUE.equals(existing.getDefaultModel());
        if (Boolean.TRUE.equals(request.getDefaultModel())) {
            clearDefaultExcept(modelId);
        }

        LambdaUpdateWrapper<LlmModelConfig> update = new LambdaUpdateWrapper<>();
        update.eq(LlmModelConfig::getId, modelId)
                .set(LlmModelConfig::getModelKey, modelKey)
                .set(LlmModelConfig::getName, request.getName().trim())
                .set(LlmModelConfig::getProvider, normalizeProvider(request.getProvider()))
                .set(LlmModelConfig::getBaseUrl, request.getBaseUrl().trim())
                .set(LlmModelConfig::getModelName, request.getModelName().trim())
                .set(LlmModelConfig::getReasoningModelName,
                        trimToNull(request.getReasoningModelName()))
                .set(LlmModelConfig::getTemperature, normalizeTemperature(request.getTemperature()))
                .set(LlmModelConfig::getTopP, normalizeTopP(request.getTopP()))
                .set(LlmModelConfig::getMaxTokens, normalizeMaxTokens(request.getMaxTokens()))
                .set(LlmModelConfig::getContextWindowChars,
                        normalizeContextWindowChars(request.getContextWindowChars()))
                .set(LlmModelConfig::getTimeoutSeconds, normalizeTimeout(request.getTimeoutSeconds()))
                .set(LlmModelConfig::getMaxConnections,
                        normalizePoolSize(request.getMaxConnections(), "最大连接数"))
                .set(LlmModelConfig::getMaxConnectionsPerRoute,
                        normalizePoolSize(request.getMaxConnectionsPerRoute(), "单路由最大连接数"))
                .set(LlmModelConfig::getConnectionRequestTimeoutSeconds,
                        normalizePoolSeconds(request.getConnectionRequestTimeoutSeconds(), "获取连接超时"))
                .set(LlmModelConfig::getIdleTimeoutSeconds,
                        normalizePoolSeconds(request.getIdleTimeoutSeconds(), "空闲连接回收时间"))
                .set(LlmModelConfig::getConnectionTtlSeconds,
                        normalizePoolSeconds(request.getConnectionTtlSeconds(), "连接存活时间"))
                .set(LlmModelConfig::getConnectTimeoutSeconds,
                        normalizePoolSeconds(request.getConnectTimeoutSeconds(), "连接超时"))
                .set(LlmModelConfig::getReasoningEffort, trimToNull(request.getReasoningEffort()))
                .set(LlmModelConfig::getThinkingType, normalizeThinkingType(request.getThinkingType()))
                .set(LlmModelConfig::getReturnThinking,
                        request.getReturnThinking() == null
                                || Boolean.TRUE.equals(request.getReturnThinking()))
                .set(LlmModelConfig::getLogRequests, Boolean.TRUE.equals(request.getLogRequests()))
                .set(LlmModelConfig::getLogResponses, Boolean.TRUE.equals(request.getLogResponses()))
                .set(LlmModelConfig::getDefaultModel, defaultModel)
                .set(LlmModelConfig::getEnabled,
                        request.getEnabled() == null || Boolean.TRUE.equals(request.getEnabled()))
                .set(LlmModelConfig::getUpdatedAt, LocalDateTime.now());
        if (StringUtils.hasText(request.getApiKey())) {
            update.set(LlmModelConfig::getApiKey, secretCipher.encrypt(request.getApiKey().trim()));
        }
        modelMapper.update(null, update);
        invalidate(modelId);
        log.info("修改模型配置: key={}, default={}", modelKey, defaultModel);
        return AdminModelView.from(requireModel(modelId));
    }

    /**
     * 管理员：删除模型；引用该模型的用户自动回退到默认模型。
     */
    @Transactional
    public void deleteModel(AuthUser actor, Long modelId) {
        requireAdmin(actor);
        requireModel(modelId);
        LambdaUpdateWrapper<SysUser> clearPreference = new LambdaUpdateWrapper<>();
        clearPreference.eq(SysUser::getLlmModelId, modelId).set(SysUser::getLlmModelId, null);
        userMapper.update(null, clearPreference);
        modelMapper.deleteById(modelId);
        invalidate(modelId);
        runtimeLocks.remove(modelId);
        log.info("删除模型配置: id={}", modelId);
    }

    private String normalizeAndValidate(ModelConfigRequest request) {
        if (!StringUtils.hasText(request.getModelKey())) {
            throw new BadRequestException("模型标识不能为空");
        }
        String modelKey = request.getModelKey().trim();
        if (!MODEL_KEY_PATTERN.matcher(modelKey).matches()) {
            throw new BadRequestException("模型标识仅支持 1-64 位字母、数字、下划线和短横线");
        }
        if (!StringUtils.hasText(request.getName())) {
            throw new BadRequestException("模型名称不能为空");
        }
        checkLength(request.getName(), 128, "模型名称");
        if (!StringUtils.hasText(request.getBaseUrl())) {
            throw new BadRequestException("服务地址不能为空");
        }
        String baseUrl = request.getBaseUrl().trim();
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            throw new BadRequestException("服务地址必须以 http:// 或 https:// 开头");
        }
        checkLength(baseUrl, 512, "服务地址");
        if (!StringUtils.hasText(request.getModelName())) {
            throw new BadRequestException("模型名不能为空");
        }
        checkLength(request.getModelName(), 128, "模型名");
        checkLength(request.getReasoningModelName(), 128, "推理模型名");
        checkLength(request.getApiKey(), 512, "API Key");
        checkLength(request.getReasoningEffort(), 16, "推理强度");
        normalizeThinkingType(request.getThinkingType());
        normalizeProvider(request.getProvider());
        normalizeTemperature(request.getTemperature());
        normalizeTopP(request.getTopP());
        normalizeMaxTokens(request.getMaxTokens());
        normalizeContextWindowChars(request.getContextWindowChars());
        normalizeTimeout(request.getTimeoutSeconds());
        normalizePoolSize(request.getMaxConnections(), "最大连接数");
        normalizePoolSize(request.getMaxConnectionsPerRoute(), "单路由最大连接数");
        normalizePoolSeconds(request.getConnectionRequestTimeoutSeconds(), "获取连接超时");
        normalizePoolSeconds(request.getIdleTimeoutSeconds(), "空闲连接回收时间");
        normalizePoolSeconds(request.getConnectionTtlSeconds(), "连接存活时间");
        normalizePoolSeconds(request.getConnectTimeoutSeconds(), "连接超时");
        return modelKey;
    }

    private void applyConfig(LlmModelConfig row, ModelConfigRequest request) {
        row.setName(request.getName().trim());
        row.setProvider(normalizeProvider(request.getProvider()));
        row.setBaseUrl(request.getBaseUrl().trim());
        row.setModelName(request.getModelName().trim());
        row.setReasoningModelName(trimToNull(request.getReasoningModelName()));
        row.setTemperature(normalizeTemperature(request.getTemperature()));
        row.setTopP(normalizeTopP(request.getTopP()));
        row.setMaxTokens(normalizeMaxTokens(request.getMaxTokens()));
        row.setContextWindowChars(normalizeContextWindowChars(request.getContextWindowChars()));
        row.setTimeoutSeconds(normalizeTimeout(request.getTimeoutSeconds()));
        row.setMaxConnections(normalizePoolSize(request.getMaxConnections(), "最大连接数"));
        row.setMaxConnectionsPerRoute(
                normalizePoolSize(request.getMaxConnectionsPerRoute(), "单路由最大连接数"));
        row.setConnectionRequestTimeoutSeconds(normalizePoolSeconds(
                request.getConnectionRequestTimeoutSeconds(), "获取连接超时"));
        row.setIdleTimeoutSeconds(normalizePoolSeconds(
                request.getIdleTimeoutSeconds(), "空闲连接回收时间"));
        row.setConnectionTtlSeconds(normalizePoolSeconds(
                request.getConnectionTtlSeconds(), "连接存活时间"));
        row.setConnectTimeoutSeconds(normalizePoolSeconds(
                request.getConnectTimeoutSeconds(), "连接超时"));
        row.setReasoningEffort(trimToNull(request.getReasoningEffort()));
        row.setThinkingType(normalizeThinkingType(request.getThinkingType()));
        row.setReturnThinking(request.getReturnThinking() == null
                || Boolean.TRUE.equals(request.getReturnThinking()));
        row.setLogRequests(Boolean.TRUE.equals(request.getLogRequests()));
        row.setLogResponses(Boolean.TRUE.equals(request.getLogResponses()));
        row.setEnabled(request.getEnabled() == null || Boolean.TRUE.equals(request.getEnabled()));
    }

    private String normalizeProvider(String rawProvider) {
        if (!StringUtils.hasText(rawProvider)) {
            return LlmModelConfig.PROVIDER_OPENAI;
        }
        String provider = rawProvider.trim().toLowerCase();
        if ("openai".equals(provider) || "openai_compatible".equals(provider)
                || LlmModelConfig.PROVIDER_OPENAI.equals(provider)) {
            return LlmModelConfig.PROVIDER_OPENAI;
        }
        if (LlmModelConfig.PROVIDER_OLLAMA.equals(provider)) {
            return LlmModelConfig.PROVIDER_OLLAMA;
        }
        throw new BadRequestException("协议类型仅支持 " + LlmModelConfig.PROVIDER_OPENAI
                + " 或 " + LlmModelConfig.PROVIDER_OLLAMA);
    }

    private String normalizeThinkingType(String raw) {
        String value = trimToNull(raw);
        if (value == null) {
            return null;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if ("enabled".equals(lower) || "disabled".equals(lower)) {
            return lower;
        }
        throw new BadRequestException("思考模式仅支持 enabled / disabled，或留空不下发");
    }

    private Double normalizeTemperature(Double temperature) {
        if (temperature == null) {
            return null;
        }
        if (temperature < 0D || temperature > 2D) {
            throw new BadRequestException("temperature 需要介于 0 和 2 之间");
        }
        return temperature;
    }

    private Double normalizeTopP(Double topP) {
        if (topP == null) {
            return null;
        }
        if (topP < 0.01D || topP > 1D) {
            throw new BadRequestException("topP 需要介于 0.01 和 1 之间，留空表示不下发");
        }
        return topP;
    }

    private Integer normalizeMaxTokens(Integer maxTokens) {
        if (maxTokens == null) {
            return null;
        }
        if (maxTokens <= 0 || maxTokens > MAX_TOKENS_LIMIT) {
            throw new BadRequestException("maxTokens 需要介于 1 和 " + MAX_TOKENS_LIMIT + " 之间");
        }
        return maxTokens;
    }

    private Integer normalizeTimeout(Integer timeoutSeconds) {
        if (timeoutSeconds == null) {
            return null;
        }
        if (timeoutSeconds <= 0 || timeoutSeconds > MAX_TIMEOUT_SECONDS) {
            throw new BadRequestException("timeoutSeconds 需要介于 1 和 "
                    + MAX_TIMEOUT_SECONDS + " 之间");
        }
        return timeoutSeconds;
    }

    /**
     * 模型上下文输入上限：不同模型的上下文窗口不同，由管理员在模型配置中维护。
     * 留空时回退到 agent.context.max-conversation-chars。
     */
    private Integer normalizeContextWindowChars(Integer value) {
        if (value == null) {
            return null;
        }
        if (value < 1000 || value > MAX_CONTEXT_WINDOW_CHARS) {
            throw new BadRequestException("上下文输入上限需要介于 1000 和 "
                    + MAX_CONTEXT_WINDOW_CHARS + " 字符之间，留空使用全局默认");
        }
        return value;
    }

    private Integer normalizePoolSize(Integer value, String fieldName) {
        if (value == null) {
            return null;
        }
        if (value <= 0 || value > MAX_POOL_SIZE) {
            throw new BadRequestException(fieldName + " 需要介于 1 和 "
                    + MAX_POOL_SIZE + " 之间");
        }
        return value;
    }

    private Integer normalizePoolSeconds(Integer value, String fieldName) {
        if (value == null) {
            return null;
        }
        if (value <= 0 || value > MAX_POOL_SECONDS) {
            throw new BadRequestException(fieldName + " 需要介于 1 和 "
                    + MAX_POOL_SECONDS + " 秒之间");
        }
        return value;
    }

    private void clearDefaultExcept(Long keepId) {
        LambdaUpdateWrapper<LlmModelConfig> update = new LambdaUpdateWrapper<>();
        update.eq(LlmModelConfig::getDefaultModel, true);
        if (keepId != null) {
            update.ne(LlmModelConfig::getId, keepId);
        }
        update.set(LlmModelConfig::getDefaultModel, false);
        modelMapper.update(null, update);
    }

    private Long resolveSelectedId(Long userId) {
        if (userId != null) {
            SysUser user = userMapper.selectById(userId);
            if (user != null && user.getLlmModelId() != null) {
                LlmModelConfig row = modelMapper.selectById(user.getLlmModelId());
                if (row != null && Boolean.TRUE.equals(row.getEnabled())) {
                    return row.getId();
                }
            }
        }
        LlmModelConfig fallback = modelMapper.selectPreferredEnabled();
        return fallback == null ? null : fallback.getId();
    }

    private ModelRuntime runtime(LlmModelConfig row) {
        long requestedUpdated = toEpochMillis(row.getUpdatedAt());
        ModelRuntime cached = runtimeCache.get(row.getId());
        if (cached != null && cached.updatedAtMillis() >= requestedUpdated) {
            return cached;
        }
        // 同一模型的并发首次加载串行化，避免重复创建 ModelRuntime 与 Apache 连接池。
        synchronized (lockFor(row.getId())) {
            cached = runtimeCache.get(row.getId());
            if (cached != null && cached.updatedAtMillis() >= requestedUpdated) {
                return cached;
            }
            // 锁内重读一次，避免线程持有的旧 row 覆盖管理员刚保存的新配置。
            LlmModelConfig fresh = modelMapper.selectById(row.getId());
            if (fresh == null) {
                return null;
            }
            long freshUpdated = toEpochMillis(fresh.getUpdatedAt());
            cached = runtimeCache.get(row.getId());
            if (cached != null && cached.updatedAtMillis() == freshUpdated) {
                return cached;
            }
            ModelRuntime runtime = ModelRuntime.from(fresh, secretCipher.decrypt(fresh.getApiKey()));
            if (runtime != null) {
                ModelRuntime previous = runtimeCache.put(row.getId(), runtime);
                if (previous != null && previous != runtime) {
                    previous.close();
                }
            }
            return runtime;
        }
    }

    private static long toEpochMillis(LocalDateTime value) {
        return value == null ? 0L : value.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private Object lockFor(Long modelId) {
        return runtimeLocks.computeIfAbsent(modelId, id -> new Object());
    }

    private void invalidate(Long modelId) {
        if (modelId == null) {
            return;
        }
        synchronized (lockFor(modelId)) {
            ModelRuntime removed = runtimeCache.remove(modelId);
            if (removed != null) {
                // 配置已变更：关闭旧连接池，防止被替换的 Apache HttpClient 泄漏。
                removed.close();
            }
        }
    }

    private void checkLength(String value, int maxLength, String fieldName) {
        if (value != null && value.trim().length() > maxLength) {
            throw new BadRequestException(fieldName + "长度不能超过 " + maxLength + " 字符");
        }
    }

    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private void requireAdmin(AuthUser actor) {
        if (actor == null || !actor.isAdmin()) {
            throw new ForbiddenException("仅管理员可执行该操作");
        }
    }

    private LlmModelConfig requireModel(Long modelId) {
        LlmModelConfig row = modelId == null ? null : modelMapper.selectById(modelId);
        if (row == null) {
            throw new NotFoundException("模型不存在: " + modelId);
        }
        return row;
    }
}

