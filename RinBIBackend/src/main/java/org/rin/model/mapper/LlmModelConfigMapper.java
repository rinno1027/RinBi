package org.rin.model.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.rin.model.entity.LlmModelConfig;

import java.util.List;

/**
 * 大模型配置访问入口。
 *
 * <p>查询统一「默认模型优先、其次按创建顺序」，保证管理员不指定时也有稳定的兜底顺序。</p>
 */
@Mapper
public interface LlmModelConfigMapper extends BaseMapper<LlmModelConfig> {

    /**
     * 管理员列表：包含停用模型，默认模型置顶。
     */
    @Select("SELECT * FROM llm_model ORDER BY default_model DESC, id ASC")
    List<LlmModelConfig> selectAllOrdered();

    /**
     * 可选模型列表：只返回启用中的模型。
     */
    @Select("SELECT * FROM llm_model WHERE enabled = TRUE ORDER BY default_model DESC, id ASC")
    List<LlmModelConfig> selectEnabledOrdered();

    @Select("SELECT * FROM llm_model WHERE model_key = #{modelKey} LIMIT 1")
    LlmModelConfig selectByKey(@Param("modelKey") String modelKey);

    /**
     * 全局默认模型；没有显式默认时返回第一个启用中的模型。
     */
    @Select("SELECT * FROM llm_model WHERE enabled = TRUE "
            + "ORDER BY default_model DESC, id ASC LIMIT 1")
    LlmModelConfig selectPreferredEnabled();
}
