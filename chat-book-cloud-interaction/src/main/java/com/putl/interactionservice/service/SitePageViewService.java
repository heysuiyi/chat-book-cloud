package com.putl.interactionservice.service;

import com.putl.interactionservice.mapper.SitePageViewMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class SitePageViewService {

    private static final ZoneId STATISTICS_ZONE = ZoneId.of("Asia/Shanghai");

    private static final Pattern VISITOR_ID = Pattern.compile("[0-9a-f]{32}");

    private final SitePageViewMapper mapper;

    @Transactional
    public void record(Page page, String visitor) {
        LocalDate date = LocalDate.now(STATISTICS_ZONE);
        mapper.increment(date, page.name());
        if (visitor != null && VISITOR_ID.matcher(visitor).matches()) {
            mapper.recordVisitor(date, hashVisitor(visitor));
        }
    }

    @Transactional(readOnly = true)
    public Summary stats(int days) {
        LocalDate today = LocalDate.now(STATISTICS_ZONE);
        LocalDate start = today.minusDays(days - 1L);
        Map<LocalDate, Long> dailyCounts = new HashMap<>();
        Map<String, Long> pageCounts = new HashMap<>();

        for (var row : mapper.findRange(start, today)) {
            dailyCounts.merge(row.viewDate(), row.viewCount(), Long::sum);
            pageCounts.merge(row.pageKey(), row.viewCount(), Long::sum);
        }

        Map<LocalDate, Long> visitorCounts = new HashMap<>();
        for (var row : mapper.findDailyVisitors(start, today)) {
            visitorCounts.put(row.visitDate(), row.count());
        }

        List<Day> daily = start.datesUntil(today.plusDays(1))
                .map(date -> new Day(date.toString(), dailyCounts.getOrDefault(date, 0L),
                        visitorCounts.getOrDefault(date, 0L)))
                .toList();
        List<PageCount> pages = pageCounts.entrySet().stream()
                .map(row -> new PageCount(row.getKey(), row.getValue()))
                .sorted(Comparator.comparingLong(PageCount::views).reversed().thenComparing(PageCount::page))
                .limit(5)
                .toList();
        long total = daily.stream().mapToLong(Day::views).sum();
        return new Summary(total, dailyCounts.getOrDefault(today, 0L),
                mapper.countUniqueVisitors(start, today), visitorCounts.getOrDefault(today, 0L), daily, pages);
    }

    private byte[] hashVisitor(String visitor) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(visitor.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public enum Page {
        Home, CategoryArticles, Learn, Practice, Backend, Frontend, Mysql, Algorithm, Article,
        Favorites, Message, History, PublicProfile, Profile, ProfileEdit, Chat, UserSearch,
        ChatPublicProfile, CreativeHome, Content, Drafts, AgentModels, AgentStudio, Write, Edit, Login
    }

    public record Summary(long total, long today, long uniqueVisitors, long todayUniqueVisitors,
                          List<Day> daily, List<PageCount> pages) {
    }

    public record Day(String date, long views, long uniqueVisitors) {
    }

    public record PageCount(String page, long views) {
    }
}
