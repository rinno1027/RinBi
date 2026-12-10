package org.rin.report.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.rin.report.entity.ReportBookmarkEntity;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 报表收藏访问入口。
 */
@Mapper
public interface ReportBookmarkMapper extends BaseMapper<ReportBookmarkEntity> {

    /**
     * 同一用户下收藏名称是否已存在。
     */
    @Select("SELECT COUNT(*) FROM report_bookmark WHERE user_id = #{userId} AND title = #{title}")
    long countByUserAndTitle(@Param("userId") Long userId, @Param("title") String title);

    @Select("<script>SELECT COUNT(*) FROM report_bookmark WHERE user_id = #{userId}"
            + "<if test='title != null and title != \"\"'>"
            + " AND title LIKE CONCAT('%', #{title}, '%')</if>"
            + "<if test='templateName != null and templateName != \"\"'>"
            + " AND template_name LIKE CONCAT('%', #{templateName}, '%')</if>"
            + "<if test='databaseKey != null and databaseKey != \"\"'>"
            + " AND database_key = #{databaseKey}</if>"
            + "<if test='startTime != null'> AND created_at &gt;= #{startTime}</if>"
            + "<if test='endTime != null'> AND created_at &lt; #{endTime}</if>"
            + "</script>")
    long countByUser(@Param("userId") Long userId,
                     @Param("title") String title,
                     @Param("templateName") String templateName,
                     @Param("databaseKey") String databaseKey,
                     @Param("startTime") LocalDateTime startTime,
                     @Param("endTime") LocalDateTime endTime);

    @Select("<script>SELECT * FROM report_bookmark WHERE user_id = #{userId}"
            + "<if test='title != null and title != \"\"'>"
            + " AND title LIKE CONCAT('%', #{title}, '%')</if>"
            + "<if test='templateName != null and templateName != \"\"'>"
            + " AND template_name LIKE CONCAT('%', #{templateName}, '%')</if>"
            + "<if test='databaseKey != null and databaseKey != \"\"'>"
            + " AND database_key = #{databaseKey}</if>"
            + "<if test='startTime != null'> AND created_at &gt;= #{startTime}</if>"
            + "<if test='endTime != null'> AND created_at &lt; #{endTime}</if>"
            + " ORDER BY created_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    List<ReportBookmarkEntity> selectPageByUser(@Param("userId") Long userId,
                                                @Param("title") String title,
                                                @Param("templateName") String templateName,
                                                @Param("databaseKey") String databaseKey,
                                                @Param("startTime") LocalDateTime startTime,
                                                @Param("endTime") LocalDateTime endTime,
                                                @Param("offset") int offset,
                                                @Param("limit") int limit);
}
