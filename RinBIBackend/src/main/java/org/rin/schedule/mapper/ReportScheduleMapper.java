package org.rin.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.rin.schedule.entity.ReportScheduleEntity;

import java.util.List;

/**
 * 报表定时任务访问入口。
 */
@Mapper
public interface ReportScheduleMapper extends BaseMapper<ReportScheduleEntity> {

    /**
     * 当前用户的任务数量（用于配置上限校验）。
     */
    @Select("SELECT COUNT(*) FROM report_schedule WHERE user_id = #{userId}")
    long countByUser(@Param("userId") Long userId);

    /**
     * 同一用户下任务名称是否已存在。
     */
    @Select("SELECT COUNT(*) FROM report_schedule WHERE user_id = #{userId} AND title = #{title}")
    long countByUserAndTitle(@Param("userId") Long userId, @Param("title") String title);

    /**
     * 分页统计：普通用户只看自己的任务，管理员传 userId=null 时查看全部。
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM report_schedule s
            JOIN sys_user u ON u.id = s.user_id
            <where>
                <if test="userId != null">AND s.user_id = #{userId}</if>
                <if test="keyword != null and keyword != ''">
                    AND (s.title ILIKE CONCAT('%', #{keyword}, '%')
                         OR s.template_name ILIKE CONCAT('%', #{keyword}, '%')
                         OR u.username ILIKE CONCAT('%', #{keyword}, '%')
                         OR u.display_name ILIKE CONCAT('%', #{keyword}, '%'))
                </if>
                <if test="status != null and status != ''">AND s.status = #{status}</if>
            </where>
            </script>
            """)
    long countPage(@Param("userId") Long userId,
                   @Param("keyword") String keyword,
                   @Param("status") String status);

    /**
     * 分页查询任务，同时带出所属用户信息供管理员查看。
     */
    @Select("""
            <script>
            SELECT s.*, u.username AS owner_username, u.display_name AS owner_display_name
            FROM report_schedule s
            JOIN sys_user u ON u.id = s.user_id
            <where>
                <if test="userId != null">AND s.user_id = #{userId}</if>
                <if test="keyword != null and keyword != ''">
                    AND (s.title ILIKE CONCAT('%', #{keyword}, '%')
                         OR s.template_name ILIKE CONCAT('%', #{keyword}, '%')
                         OR u.username ILIKE CONCAT('%', #{keyword}, '%')
                         OR u.display_name ILIKE CONCAT('%', #{keyword}, '%'))
                </if>
                <if test="status != null and status != ''">AND s.status = #{status}</if>
            </where>
            ORDER BY s.created_at DESC, s.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<ReportScheduleEntity> selectPage(@Param("userId") Long userId,
                                          @Param("keyword") String keyword,
                                          @Param("status") String status,
                                          @Param("offset") int offset,
                                          @Param("limit") int limit);
}
