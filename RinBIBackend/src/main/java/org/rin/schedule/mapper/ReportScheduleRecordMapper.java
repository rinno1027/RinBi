package org.rin.schedule.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.rin.schedule.entity.ReportScheduleRecordEntity;

import java.util.List;

/**
 * 定时任务执行历史访问入口。
 */
@Mapper
public interface ReportScheduleRecordMapper extends BaseMapper<ReportScheduleRecordEntity> {

    @Select("SELECT COUNT(*) FROM report_schedule_record WHERE schedule_id = #{scheduleId}")
    long countBySchedule(@Param("scheduleId") Long scheduleId);

    @Select("SELECT * FROM report_schedule_record WHERE schedule_id = #{scheduleId} "
            + "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<ReportScheduleRecordEntity> selectPageBySchedule(@Param("scheduleId") Long scheduleId,
                                                          @Param("offset") int offset,
                                                          @Param("limit") int limit);
}
