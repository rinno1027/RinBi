package org.rin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.rin.agent.AgentStatus;
import org.rin.auth.AuthService;
import org.rin.auth.AuthUser;
import org.rin.agent.ReasoningStreamClient;
import org.rin.agent.dto.ChatResponse;
import org.rin.agent.dto.ReasoningStreamResult;
import org.rin.model.ModelConfigService;
import org.rin.rule.StatRuleService;
import org.rin.rule.dto.StatRuleInputFieldRequest;
import org.rin.rule.dto.StatRuleRequest;
import org.rin.rule.dto.StatRuleView;
import org.rin.rule.entity.StatRule;
import org.rin.rule.mapper.StatRuleMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 用 Mock 模型跑通 Controller → AgentService → SqlGuard → H2 → 结果整理的完整链路，
 * 不依赖真实大模型服务。聊天接口以 SSE 返回，测试会等待异步流结束后再断言事件内容。
 */
@SpringBootTest(classes = AppStart.class)
@AutoConfigureMockMvc
// dev 配置为了调试开启了 SQL 回显，这里覆盖为默认值以验证“默认不泄漏 SQL”。
@TestPropertySource(properties = "agent.sql.expose-sql=false")
class AgentChatFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthService authService;

    @Autowired
    private StatRuleService statRuleService;

    @Autowired
    private StatRuleMapper statRuleMapper;

    @MockitoBean
    private StreamingChatModel chatModel;

    /**
     * 模型配置改由数据库管理，这里固定返回 null 让 LlmService 使用上面 mock 的兜底模型，
     * 避免测试结果受本地 llm_model 表内容影响。
     */
    @MockitoBean
    private ModelConfigService modelConfigService;

    @MockitoBean
    private ReasoningStreamClient reasoningStreamClient;

    private String token;
    private Long adminId;
    private AuthUser adminUser;
    private final List<String> ruleCodes = new ArrayList<>();
    private String lastPlanPrompt;

    @BeforeEach
    void login() {
        // bootstrap 会创建默认管理员 admin/admin123，并挂载 H2 演示数据源 demo。
        AuthService.LoginResult result = authService.login("admin", "admin123");
        token = result.token();
        adminId = result.user().id();
        adminUser = result.user();
    }

    @AfterEach
    void cleanUpRules() {
        for (String ruleCode : ruleCodes) {
            statRuleMapper.delete(new LambdaQueryWrapper<StatRule>()
                    .eq(StatRule::getRuleCode, ruleCode));
        }
        ruleCodes.clear();
    }

    private String authHeader() {
        return "Bearer " + token;
    }

    private void stubModel(String planJson, String formattedAnswer) {
        doAnswer(invocation -> {
            ChatRequest request = invocation.getArgument(0);
            StreamingChatResponseHandler handler = invocation.getArgument(1);
            List<ChatMessage> messages = request.messages();
            ChatMessage last = messages.get(messages.size() - 1);
            String prompt = last instanceof UserMessage ? ((UserMessage) last).singleText() : "";
            if (!prompt.contains("查询结果总行数")) {
                lastPlanPrompt = prompt;
            }
            String answer = prompt.contains("查询结果总行数") ? formattedAnswer : planJson;
            handler.onPartialResponse(answer);
            handler.onCompleteResponse(dev.langchain4j.model.chat.response.ChatResponse.builder()
                    .aiMessage(AiMessage.from(answer))
                    .build());
            return null;
        }).when(chatModel).chat(any(ChatRequest.class), any(StreamingChatResponseHandler.class));

        doAnswer(invocation -> {
            Consumer<String> onReasoning = invocation.getArgument(2);
            Consumer<String> onToken = invocation.getArgument(3);
            String reasoning = "先按地区统计客户数量，再按数量降序排列。";
            onReasoning.accept("先按地区统计客户数量");
            onReasoning.accept("，再按数量降序排列。");
            onToken.accept(formattedAnswer);
            return ReasoningStreamResult.builder()
                    .reasoning(reasoning)
                    .content(formattedAnswer)
                    .build();
        }).when(reasoningStreamClient).stream(anyString(), anyString(), any(), any());
    }

    /**
     * 执行请求并等待 SSE 异步流写完，返回完整的响应文本。
     */
    private String performChat(String body) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", authHeader())
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult dispatched = mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andReturn();
        return dispatched.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String eventData(String content, String eventName) {
        String marker = "event:" + eventName + "\n";
        int eventIndex = content.indexOf(marker);
        assertTrue(eventIndex >= 0, "未找到 SSE 事件 " + eventName + "，响应内容：" + content);
        int dataIndex = content.indexOf("data:", eventIndex + marker.length());
        assertTrue(dataIndex >= 0, "SSE 事件缺少 data：" + eventName);
        int start = dataIndex + "data:".length();
        int end = content.indexOf('\n', start);
        return end < 0 ? content.substring(start) : content.substring(start, end);
    }

    @Test
    void executesReadOnlyQueryAndFormatsAnswer() throws Exception {
        stubModel("{\"feasible\":true,\"database\":\"demo\","
                        + "\"sql\":\"SELECT region, COUNT(*) AS 客户数量 FROM customer "
                        + "GROUP BY region ORDER BY 客户数量 DESC\","
                        + "\"explanation\":\"按地区统计客户数\"}",
                "华东地区客户数量最多。");

        String content = performChat("{\"question\":\"每个地区有多少客户？\",\"conversationId\":\"flow-ok\"}");

        assertTrue(content.contains("event:meta"), "应包含 meta 事件：" + content);
        assertTrue(content.contains("event:reasoning"), "应包含 reasoning 事件：" + content);
        assertTrue(content.contains("event:done"), "应包含 done 事件：" + content);
        assertTrue(content.contains("event:token"), "答案应逐片推送：" + content);
        assertTrue(content.indexOf("event:token") < content.indexOf("event:done"),
                "token 事件应早于 done 事件：" + content);
        assertEquals("华东地区客户数量最多。",
                objectMapper.readValue(eventData(content, "token"), String.class));
        assertEquals("先按地区统计客户数量",
                objectMapper.readValue(eventData(content, "reasoning"), String.class));

        ChatResponse meta = objectMapper.readValue(eventData(content, "meta"), ChatResponse.class);
        assertEquals(AgentStatus.SUCCESS, meta.getStatus());
        assertEquals("demo", meta.getDatabase());
        assertEquals("flow-ok", meta.getConversationId());
        assertNull(meta.getAnswer());
        assertNull(meta.getReasoning());
        assertNull(meta.getSql(), "默认不返回 SQL，避免泄漏真实表名/字段名");
        assertEquals("所属地区", meta.getTable().getColumns().get(0), "列名应使用字段注释");

        ChatResponse done = objectMapper.readValue(eventData(content, "done"), ChatResponse.class);
        assertEquals(AgentStatus.SUCCESS, done.getStatus());
        assertEquals("demo", done.getDatabase());
        assertEquals("flow-ok", done.getConversationId());
        assertEquals("华东地区客户数量最多。", done.getAnswer());
        assertEquals("先按地区统计客户数量，再按数量降序排列。", done.getReasoning());
        assertEquals(Integer.valueOf(7), done.getRowCount());
        assertEquals("所属地区", done.getTable().getColumns().get(0), "列名应使用字段注释");
        assertEquals("客户数量", done.getTable().getColumns().get(1));
        assertNull(done.getSql(), "默认不返回 SQL，避免泄漏真实表名/字段名");
        assertEquals("华东", done.getTable().getRows().get(0).get(0));
        assertTrue(done.getElapsedMs() != null && done.getElapsedMs() >= 0);
    }

    @Test
    void allocatesConversationIdFromDatabaseSequence() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/conversations/next-id")
                        .param("feature", "REPORT")
                        .header("Authorization", authHeader()))
                .andExpect(status().isOk())
                .andReturn();
        String conversationId = objectMapper.readTree(
                        result.getResponse().getContentAsByteArray())
                .path("conversationId").asText();
        assertTrue(conversationId.matches("rep-\\d{8}-\\d+"),
                "会话 ID 应由数据库序列生成并带日期段，实际为：" + conversationId);
    }

    @Test
    void generatesConversationIdFromDatabaseSequenceWhenOmitted() throws Exception {
        stubModel("{\"feasible\":true,\"database\":\"demo\","
                        + "\"sql\":\"SELECT region, COUNT(*) AS 客户数量 FROM customer "
                        + "GROUP BY region ORDER BY 客户数量 DESC\","
                        + "\"explanation\":\"按地区统计客户数\"}",
                "华东地区客户数量最多。");

        String content = performChat("{\"question\":\"每个地区有多少客户？\"}");

        ChatResponse meta = objectMapper.readValue(eventData(content, "meta"), ChatResponse.class);
        assertNotNull(meta.getConversationId());
        assertTrue(meta.getConversationId().matches("conv-\\d{8}-\\d+"),
                "会话 ID 应来自数据库序列并带日期段，实际为：" + meta.getConversationId());
        ChatResponse done = objectMapper.readValue(eventData(content, "done"), ChatResponse.class);
        assertEquals(meta.getConversationId(), done.getConversationId());
    }

    @Test
    void blocksWriteSqlWithoutExecutingIt() throws Exception {
        stubModel("{\"feasible\":true,\"database\":\"demo\","
                        + "\"sql\":\"DELETE FROM customer\"}",
                "不应被调用");

        String content = performChat("{\"question\":\"删除所有客户\",\"conversationId\":\"flow-unsafe\"}");
        ChatResponse done = objectMapper.readValue(eventData(content, "done"), ChatResponse.class);

        assertEquals(AgentStatus.UNSAFE_SQL, done.getStatus());
        assertEquals("demo", done.getDatabase());
        assertNull(done.getTable());
        assertNull(done.getSql(), "默认不返回 SQL，避免泄漏真实表名/字段名");
    }

    @Test
    void returnsNotFeasibleWhenModelRejectsQuestion() throws Exception {
        stubModel("{\"feasible\":false,\"reason\":\"当前数据没有 customer.id 对应的员工信息\"}",
                "不应被调用");

        String content = performChat("{\"question\":\"员工工资是多少？\",\"conversationId\":\"flow-no\"}");
        ChatResponse done = objectMapper.readValue(eventData(content, "done"), ChatResponse.class);

        // 未指定 database 时也要用全部已授权数据源的注释清洗模型输出。
        assertEquals(AgentStatus.NOT_FEASIBLE, done.getStatus());
        assertEquals("当前数据没有 客户编号 对应的员工信息", done.getReason());
        assertEquals("当前数据没有 客户编号 对应的员工信息", done.getAnswer());
    }

    @Test
    void injectsSelectedRulesIntoPlanningPrompt() throws Exception {
        String ruleCode = "IT_PROMPT_" + System.nanoTime();
        StatRuleRequest rule = new StatRuleRequest();
        rule.setDataSourceKey("demo");
        rule.setRuleCode(ruleCode);
        rule.setRuleName("客户数量统计口径");
        rule.setRuleDescription("按所属地区统计客户数量");
        rule.setFormula("COUNT(customer.id)");
        rule.setBusinessRule("排除已删除客户");
        StatRuleInputFieldRequest field = new StatRuleInputFieldRequest();
        field.setSourceTable("customer");
        field.setFieldName("region");
        field.setFieldDescription("所属地区");
        rule.setInputFields(List.of(field));
        StatRuleView created = statRuleService.createRule(adminUser, rule);
        ruleCodes.add(ruleCode);

        stubModel("{\"feasible\":true,\"database\":\"demo\","
                        + "\"sql\":\"SELECT region, COUNT(*) AS 客户数量 FROM customer \""
                        + "GROUP BY region ORDER BY 客户数量 DESC\","
                        + "\"explanation\":\"按地区统计客户数\"}",
                "华东地区客户数量最多。");

        performChat("{\"question\":\"每个地区有多少客户？\",\"database\":\"demo\","
                + "\"conversationId\":\"flow-rule\",\"ruleIds\":[" + created.getId() + "]}");

        assertTrue(lastPlanPrompt.contains("用户勾选的统计规则"),
                "规划提示词应包含规则区块：" + lastPlanPrompt);
        assertTrue(lastPlanPrompt.contains(ruleCode), "规划提示词应包含规则代码");
        assertTrue(lastPlanPrompt.contains("COUNT(customer.id)"), "规划提示词应包含计算公式");
        assertTrue(lastPlanPrompt.contains("\"fieldName\":\"region\""),
                "规划提示词应包含规则输入字段");

        // 未指定数据源时不允许使用规则，避免把规则套到模型自动选择的另一个库上。
        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"每个地区有多少客户？\",\"ruleIds\":["
                                + created.getId() + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", org.hamcrest.Matchers.containsString("未指定数据源")));
    }

    @Test
    void rejectsInvalidRequestAndClearsConversation() throws Exception {
        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        mockMvc.perform(delete("/api/agent/conversations/flow-ok")
                        .header("Authorization", authHeader()))
                .andExpect(status().isNoContent());

        // 未登录访问受保护接口应返回 401
        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"每个地区有多少客户？\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
