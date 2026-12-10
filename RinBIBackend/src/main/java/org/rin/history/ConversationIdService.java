package org.rin.history;

import org.rin.history.mapper.ConversationIdMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * 会话 ID 生成服务：统一从 PostgreSQL 序列 {@code conversation_id_seq} 取号。
 *
 * <p>数据问答使用 {@code conv-<yyyyMMdd>-<序号>}，智能报表使用
 * {@code rep-<yyyyMMdd>-<序号>}；两者共用同一个序列，日期段标明创建日期，
 * 避免并发冲突，也不再依赖 UUID 或前端随机数。</p>
 */
@Service
public class ConversationIdService {

    private static final String DATA_QA_PREFIX = "conv";
    private static final String REPORT_PREFIX = "rep";
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.BASIC_ISO_DATE;

    @Autowired
    private ConversationIdMapper conversationIdMapper;

    /**
     * 根据功能类型生成会话 ID。
     */
    public String nextId(String featureType) {
        Long sequence = conversationIdMapper.nextval();
        if (sequence == null) {
            throw new IllegalStateException("无法从数据库序列生成会话 ID");
        }
        String prefix = HistoryService.FEATURE_REPORT.equalsIgnoreCase(featureType)
                ? REPORT_PREFIX : DATA_QA_PREFIX;
        String date = LocalDate.now().format(DATE_FORMAT);
        return prefix + "-" + date + "-" + String.format("%04d", sequence);
    }

    public String nextDataQaId() {
        return nextId(HistoryService.FEATURE_DATA_QA);
    }

    public String nextReportId() {
        return nextId(HistoryService.FEATURE_REPORT);
    }
}
