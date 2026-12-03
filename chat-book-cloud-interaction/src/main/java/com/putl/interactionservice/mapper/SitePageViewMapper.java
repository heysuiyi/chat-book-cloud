package com.putl.interactionservice.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface SitePageViewMapper {

    @Insert("""
        INSERT INTO site_page_view_daily (view_date, page_key, view_count)
        VALUES (#{date}, #{page}, 1)
        ON DUPLICATE KEY UPDATE view_count = view_count + 1
        """)
    void increment(@Param("date") LocalDate date, @Param("page") String page);

    @Select("""
        SELECT view_date AS viewDate, page_key AS pageKey, view_count AS viewCount
        FROM site_page_view_daily
        WHERE view_date BETWEEN #{start} AND #{end}
        """)
    List<DailyPage> findRange(@Param("start") LocalDate start, @Param("end") LocalDate end);

    @Insert("""
        INSERT INTO site_unique_visit_daily (visit_date, visitor_hash)
        VALUES (#{date}, #{hash})
        ON DUPLICATE KEY UPDATE visitor_hash = visitor_hash
        """)
    void recordVisitor(@Param("date") LocalDate date, @Param("hash") byte[] hash);

    @Select("""
        SELECT visit_date AS visitDate, COUNT(*) AS count
        FROM site_unique_visit_daily
        WHERE visit_date BETWEEN #{start} AND #{end}
        GROUP BY visit_date
        """)
    List<DailyVisitors> findDailyVisitors(@Param("start") LocalDate start, @Param("end") LocalDate end);

    @Select("""
        SELECT COUNT(DISTINCT visitor_hash)
        FROM site_unique_visit_daily
        WHERE visit_date BETWEEN #{start} AND #{end}
        """)
    long countUniqueVisitors(@Param("start") LocalDate start, @Param("end") LocalDate end);

    record DailyVisitors(LocalDate visitDate, long count) {
    }

    record DailyPage(LocalDate viewDate, String pageKey, long viewCount) {
    }
}
