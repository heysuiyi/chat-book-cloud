package com.putl.userservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.userservice.mapper.entity.AdminOperationLogDO;
import fun.amireux.chat.book.framework.common.pojo.AdminAudit;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AdminOperationLogMapper extends BaseMapper<AdminOperationLogDO> {
    @Insert("""
            <script>
            INSERT INTO admin_operation_log
              (audit_request_id, audit_position, operator_id, operator_name, action, target_type,
               target_id, target_key, ip, result, create_time)
            VALUES
            <foreach collection="targets" item="target" index="position" separator=",">
              (#{requestId}, #{offset} + #{position}, #{event.operatorId}, #{event.operatorName}, #{event.action},
               #{event.targetType}, #{target.id}, #{target.key}, #{event.ip}, 'UNKNOWN', #{createdAt})
            </foreach>
            ON DUPLICATE KEY UPDATE audit_position = audit_position
            </script>
            """)
    void startAudit(@Param("requestId") String requestId, @Param("event") AdminAudit.Start event,
                    @Param("createdAt") LocalDateTime createdAt, @Param("offset") int offset,
                    @Param("targets") List<AdminAudit.Target> targets);

    @Update("""
            UPDATE admin_operation_log
            SET result = #{event.result}, result_code = #{event.resultCode},
                target_id = COALESCE(target_id, #{event.createdTargetId})
            WHERE audit_request_id = #{requestId} AND result = 'UNKNOWN'
            """)
    void finishAudit(@Param("requestId") String requestId, @Param("event") AdminAudit.Finish event);

}
