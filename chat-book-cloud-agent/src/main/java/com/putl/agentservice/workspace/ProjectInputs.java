package com.putl.agentservice.workspace;

import com.putl.agentservice.harness.ProjectResourceReader;
import com.putl.agentservice.model.dto.ProjectFile;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** 文件通过 HTTP 上传。聊天帧只携带一条消息可消费一次的引用。 */
@Service
@RequiredArgsConstructor
public class ProjectInputs {
    private final StringRedisTemplate redis;

    public String stage(String user, int session, List<ProjectFile> files) {
        if (files == null || files.isEmpty() || files.size() > 20) {
            throw new IllegalArgumentException("一次请选择 1 至 20 份项目资料");
        }
        ProjectResourceReader.validateFiles(files);
        if (files.stream().mapToLong(file -> file.text().length()).sum() > 1_000_000) {
            throw new IllegalArgumentException("项目资料总长度不能超过 100 万字符");
        }
        var id = UUID.randomUUID().toString();
        redis.opsForValue().set(key(user, session, id), JsonUtil.toJsonString(files), Duration.ofMinutes(10));
        return id;
    }

    public List<ProjectFile> take(String user, int session, String id) {
        var value = redis.opsForValue().getAndDelete(key(user, session, id));
        if (value == null) throw new IllegalArgumentException("资料已失效或不属于当前对话，请重新选择");
        return List.of(JsonUtil.parseObject(value, ProjectFile[].class));
    }

    private String key(String user, int session, String id) {
        return "chatbook:project-input:v1:" + user + ":" + session + ":" + UUID.fromString(id);
    }
}
