package com.putl.agentservice.operations;

import com.putl.agentservice.client.engine.dispatch.RedisDispatchKeys;
import com.putl.agentservice.config.ModelDispatchProperties;
import com.putl.agentservice.model.vo.AiInvocationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.IntStream;

@Service
public class ModelUsageMetrics {
    private static final Logger log = LoggerFactory.getLogger(ModelUsageMetrics.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DefaultRedisScript<Long> RECORD = script("record", Long.class);
    private static final DefaultRedisScript<List> READ = script("read", List.class);
    private static final DefaultRedisScript<List> READ_DETAILS = script("details", List.class);
    private static final List<String> DETAIL_FIELDS = List.of("calls", "reported", "input", "output",
            "read", "write", "readReported", "writeReported", "hitInput", "missInput");
    private final StringRedisTemplate redis;
    private final Executor writer;
    private final String prefix;

    public ModelUsageMetrics(StringRedisTemplate redis, ModelDispatchProperties properties,
                             @Qualifier("agentUsageExecutor") Executor writer) {
        this.redis = redis;
        this.writer = writer;
        this.prefix = RedisDispatchKeys.prefix(properties.getRedisScope()) + "usage:";
    }

    public void record(String providerId, String modelKey, long channelId, AiInvocationResult<?> result) {
        Integer inputTokens = result.getTokenInput();
        Integer outputTokens = result.getTokenOutput();
        int input = inputTokens == null ? 0 : Math.max(0, inputTokens);
        int output = outputTokens == null ? 0 : Math.max(0, outputTokens);
        var cache = result.getCacheUsage();
        Long cacheRead = cache == null ? null : cache.readTokens();
        Long cacheWrite = cache == null ? null : cache.writeTokens();
        // Directory model keys and provider IDs cannot contain '|'.
        String routeKey = providerId + "|" + modelKey + "|" + channelId + "|";
        var now = LocalDateTime.now(ZONE);
        String date = now.toLocalDate().toString();
        String hour = now.truncatedTo(ChronoUnit.HOURS).toString();
        boolean splitInput = inputTokens != null && inputTokens >= 0 && cacheRead != null
                && cacheRead >= 0 && cacheRead <= input;
        try {
            writer.execute(() -> {
                try {
                    redis.execute(RECORD, List.of(prefix + "since", prefix + date,
                                    prefix + "details:since", prefix + "details:" + date,
                                    prefix + "hours:since", prefix + "hours:" + hour),
                            date, Integer.toString(input), Integer.toString(output),
                            input > 0 || output > 0 ? "1" : "0", routeKey,
                            cacheRead == null ? "" : cacheRead.toString(),
                            cacheWrite == null ? "" : cacheWrite.toString(), hour,
                            splitInput ? cacheRead.toString() : "", splitInput ? Long.toString(input - cacheRead) : "");
                } catch (DataAccessException ex) {
                    log.warn("Could not record model usage: {}", ex.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException ex) {
            log.warn("Model usage writer queue is full or closed");
        }
    }

    public Summary stats(int days) {
        var dates = dates(days);
        var keys = new ArrayList<String>(days + 1);
        keys.add(prefix + "since");
        dates.forEach(date -> keys.add(prefix + date));
        List<?> values = redis.execute(READ, keys);
        if (values == null || values.size() != 1 + 4 * days) {
            throw new IllegalStateException("Model usage query returned no result");
        }
        String since = (String) values.get(0);
        if (since.isEmpty()) return new Summary(null, List.of());
        var daily = new ArrayList<Day>(days);
        for (int index = 0; index < dates.size(); index++) {
            String date = dates.get(index).toString();
            if (date.compareTo(since) < 0) continue;
            int offset = 1 + 4 * index;
            daily.add(new Day(date, Long.parseLong((String) values.get(offset)),
                    Long.parseLong((String) values.get(offset + 1)), Long.parseLong((String) values.get(offset + 2)),
                    Long.parseLong((String) values.get(offset + 3))));
        }
        return new Summary(since, daily);
    }

    public Breakdown breakdown(int days, boolean hourly) {
        var now = LocalDateTime.now(ZONE);
        List<String> periods = hourly
                ? IntStream.rangeClosed(0, now.getHour()).mapToObj(hour -> now.toLocalDate().atTime(hour, 0).toString()).toList()
                : dates(now.toLocalDate(), days).stream().map(LocalDate::toString).toList();
        String bucketPrefix = prefix + (hourly ? "hours:" : "details:");
        var keys = new ArrayList<String>(periods.size() + 1);
        keys.add(bucketPrefix + "since");
        periods.forEach(period -> keys.add(bucketPrefix + period));
        List<?> values = redis.execute(READ_DETAILS, keys);
        if (values == null || values.size() != keys.size()) {
            throw new IllegalStateException("Model usage detail query returned no result");
        }
        String since = (String) values.get(0);
        if (since.isEmpty()) return new Breakdown(null, List.of(), List.of());
        Map<String, long[]> totals = new HashMap<>();
        var buckets = new ArrayList<UsageBucket>();
        for (int periodIndex = 0; periodIndex < periods.size(); periodIndex++) {
            String period = periods.get(periodIndex);
            if (period.compareTo(since) < 0) continue;
            Map<String, long[]> bucket = new HashMap<>();
            List<?> fields = (List<?>) values.get(periodIndex + 1);
            for (int index = 0; index < fields.size(); index += 2) {
                String field = (String) fields.get(index);
                int separator = field.lastIndexOf('|');
                int metric = DETAIL_FIELDS.indexOf(field.substring(separator + 1));
                if (metric < 0) continue;
                String route = field.substring(0, separator);
                long amount = Long.parseLong((String) fields.get(index + 1));
                bucket.computeIfAbsent(route, ignored -> new long[DETAIL_FIELDS.size()])[metric] = amount;
                totals.computeIfAbsent(route, ignored -> new long[DETAIL_FIELDS.size()])[metric] += amount;
            }
            buckets.add(new UsageBucket(period, routeRows(bucket)));
        }
        return new Breakdown(since, routeRows(totals), buckets);
    }

    private static List<RouteUsage> routeRows(Map<String, long[]> totals) {
        return totals.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(entry -> {
            var route = entry.getKey().split("\\|", 3);
            var stats = entry.getValue();
            return new RouteUsage(route[0], route[1], Long.parseLong(route[2]),
                    stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], stats[6], stats[7], stats[8], stats[9]);
        }).toList();
    }

    private static List<LocalDate> dates(int days) {
        return dates(LocalDate.now(ZONE), days);
    }

    private static List<LocalDate> dates(LocalDate today, int days) {
        return today.minusDays(days - 1L).datesUntil(today.plusDays(1)).toList();
    }

    private static <T> DefaultRedisScript<T> script(String operation, Class<T> type) {
        var script = new DefaultRedisScript<T>();
        script.setLocation(new ClassPathResource("redis/model-usage-" + operation + ".lua"));
        script.setResultType(type);
        return script;
    }

    public record Summary(String collectedSince, List<Day> daily) {}
    public record Day(String date, long calls, long callsWithUsage, long inputTokens, long outputTokens) {}
    public record Breakdown(String collectedSince, List<RouteUsage> rows, List<UsageBucket> buckets) {}
    public record UsageBucket(String period, List<RouteUsage> rows) {}
    public record RouteUsage(String providerId, String modelKey, long channelId, long calls,
                             long callsWithUsage, long inputTokens, long outputTokens, long cacheReadTokens,
                             long cacheWriteTokens, long callsWithCacheRead, long callsWithCacheWrite,
                             long inputHitTokens, long inputMissTokens) {}
}
