package org.rin.model;

/**
 * 当前线程正在使用的模型。
 *
 * <p>业务入口（数据问答、智能报表）在开始处理前按用户偏好解析模型并绑定到线程，
 * 之后 {@link org.rin.agent.LlmService} 与推理流式客户端只从本上下文取模型，
 * 从而避免把 {@code modelId} 逐层透传到每个方法参数里。</p>
 */
public final class ModelContext {

    private static final ThreadLocal<ModelRuntime> CURRENT = new ThreadLocal<>();

    private ModelContext() {
    }

    /**
     * 绑定本次请求使用的模型；{@code runtime} 为空表示使用兜底模型。
     */
    public static void bind(ModelRuntime runtime) {
        if (runtime == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(runtime);
        }
    }

    public static ModelRuntime currentOrNull() {
        return CURRENT.get();
    }

    /**
     * 当前线程模型的可读描述，用于日志追踪：名称(model key, provider)。
     * 未绑定模型时返回兜底提示，避免日志出现 null。
     */
    public static String describeCurrent() {
        ModelRuntime runtime = CURRENT.get();
        if (runtime == null) {
            return "默认模型(兜底)";
        }
        return runtime.getDisplayName() + "(" + runtime.getModelKey()
                + ", " + runtime.getProvider() + ")";
    }

    /**
     * 清理绑定，避免线程池复用时把模型带到下一个请求。
     */
    public static void unbind() {
        CURRENT.remove();
    }
}
