package com.putl.interactionservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.interactionservice.entity.ReviewDO;
import com.putl.interactionservice.controller.vo.ReviewAdminStatsVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ReviewMapper extends BaseMapper<ReviewDO> {

    @Select("SELECT * FROM review WHERE id = #{id} FOR UPDATE")
    ReviewDO lockReview(int id);

    @Select("""
        SELECT COUNT(*) AS totalCount,
               COUNT(CASE WHEN status = #{normal} THEN 1 END) AS normalCount,
               COUNT(CASE WHEN status = #{hidden} THEN 1 END) AS hiddenCount,
               COUNT(CASE WHEN status = #{deleted} THEN 1 END) AS deletedCount,
               COUNT(CASE WHEN status IN (#{hidden}, #{deleted}) THEN 1 END) AS abnormalCount
        FROM review
        """)
    ReviewAdminStatsVO selectAdminStats(@Param("normal") int normal, @Param("hidden") int hidden,
                                       @Param("deleted") int deleted);
}
