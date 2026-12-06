package com.putl.agentservice.operations;

import com.putl.agentservice.client.engine.dispatch.RedisDispatchKeys;
import com.putl.agentservice.config.ModelDispatchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

@Service
public class ModelUsageMetrics {
    private static final Logger log = LoggerFactory.getLogger(ModelUsageMetrics.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DefaultRedisScript<Long> RECORD = script("record", Long.class);
    private static final DefaultRedisScript<List> READ = script("read", List.class);
    private final StringRedisTemplate redis;
    private final Executor writer;
    private final String prefix;

    public ModelUsageMetrics(StringRedisTemplate redis, ModelDispatchProperties properties,
                             @Qualifier("agentUsageExecutor") Executor writer) {
        this.redis = redis;
        this.writer = writer;
        this.prefix = RedisDispatchKeys.prefix(properties.getRedisScope()) + "usage:";
    }

    public void record(Integer inputTokens, Integer outputTokens) {
        int input = inputTokens == null ? 0 : Math.max(0, inputTokens);
        int output = outputTokens == null ? 0 : Math.max(0, outputTokens);
        String date = LocalDate.now(ZONE).toString();
        try {
            writer.execute(() -> {
                try {
                    redis.execute(RECORD, List.of(prefix + "since", prefix + date), date,
                            Integer.toString(input), Integer.toString(output), input > 0 || output > 0 ? "1" : "0");
                } catch (DataAccessException ex) {
                    log.warn("Could not record model usage: {}", ex.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException ex) {
            log.warn("Model usage writer queue is full or closed");
        }
    }

    public Summary stats(int days) {
        LocalDate today = LocalDate.now(ZONE);
        var dates = today.minusDays(days - 1L).datesUntil(today.plusDays(1)).toList();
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

    private static <T> DefaultRedisScript<T> script(String operation, Class<T> type) {
        var script = new DefaultRedisScript<T>();
        script.setLocation(new ClassPathResource("redis/model-usage-" + operation + ".lua"));
        script.setResultType(type);
        return script;
    }

    public record Summary(String collectedSince, List<Day> daily) {}
    public record Day(String date, long calls, long callsWithUsage, long inputTokens, long outputTokens) {}
}
