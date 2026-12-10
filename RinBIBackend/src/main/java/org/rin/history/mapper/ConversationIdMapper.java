package org.rin.history.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 会话 ID 序列访问入口。
 *
 * <p>数据问答与智能报表共用 PostgreSQL 的 {@code conversation_id_seq}，
 * 由数据库保证并发下的唯一性与递增顺序。</p>
 */
@Mapper
public interface ConversationIdMapper {

    @Select("SELECT nextval('conversation_id_seq')")
    Long nextval();
}
