package com.putl.interactionservice.reading;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.interactionservice.api.dto.CommentReading;
import com.putl.interactionservice.controller.vo.ReviewListVO;
import com.putl.interactionservice.entity.ReviewDO;
import com.putl.interactionservice.enums.ReviewStatus;
import com.putl.interactionservice.mapper.ReviewMapper;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class CommentReadingService {
    public static final int AI_USER_ID = -1;
    public static final String AI_NAME = "AI 阅读助手";
    private static final int QUESTION_LIMIT = 2000;

    private final ReadingTaskMapper tasks;
    private final ReviewMapper reviews;
    private final ReadingArticleClient articles;
    private final ReadingAgentClient agent;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;

    @Value("${authentication.internal-secret:chat-book-cloud-internal-secret-key-2026}")
    private String secret;

    public void validateMention(String question, int articleId, int parentId) {
        if (question == null || question.isBlank() || question.length() > QUESTION_LIMIT) {
            throw new IllegalArgumentException("请输入 1 至 2000 字的提问");
        }
        if ((parentId != 0 && visibleThread(parentId, articleId, false).isEmpty()) || snapshot(articleId) == null) {
            throw new IllegalArgumentException("只能向 AI 提问公开文章和可见评论");
        }
    }

    public void enqueue(ReviewDO trigger) {
        tasks.enqueue(trigger.getId(), trigger.getTextId());
    }

    public void annotate(int articleId, List<ReviewListVO> comments, List<ReviewDO> rows) {
        var owners = rows.stream().collect(Collectors.toMap(ReviewDO::getId, ReviewDO::getUserId));
        var byId = comments.stream().collect(Collectors.toMap(ReviewListVO::getId, Function.identity()));
        String viewer = UserContext.getUserId();
        for (var task : tasks.forArticle(articleId)) {
            var question = byId.get(task.commentId());
            if (question != null) {
                question.setAiStatus(task.status());
                question.setAiRetryable("FAILED".equals(task.status())
                        && Objects.equals(viewer, String.valueOf(owners.get(question.getId()))));
            }
            if (task.replyId() == null) continue;
            var reply = byId.get(task.replyId());
            if (reply != null) reply.setCitations(decodeCitations(task.citations()));
        }
    }

    @Transactional
    public boolean retry(int commentId) {
        String viewer = UserContext.getUserId();
        if (viewer == null) return false;
        var task = tasks.lock(commentId);
        if (task == null || !"FAILED".equals(task.status())) return false;
        var thread = visibleThread(commentId, task.articleId(), true);
        if (thread.isEmpty() || !viewer.equals(String.valueOf(thread.get(0).getUserId()))) return false;
        return tasks.retry(commentId) == 1;
    }

    @Scheduled(fixedDelayString = "${chat-book.comment-reading.poll-ms:5000}")
    void poll() {
        for (int id : tasks.due()) {
            String token = UUID.randomUUID().toString();
            if (tasks.claim(id, token) != 1) continue;
            try {
                process(id, token);
            } catch (Exception failure) {
                // Avoid logging prompt, article or provider response text.
                log.warn("Comment reading failed for comment {} ({})", id, failure.getClass().getSimpleName());
                tasks.stop(id, token, "FAILED");
            }
        }
    }

    private void process(int id, String token) throws JsonProcessingException {
        var trigger = reviews.selectById(id);
        if (trigger == null) {
            tasks.stop(id, token, "CANCELLED");
            return;
        }
        int articleId = trigger.getTextId();
        var thread = visibleThread(id, articleId, false);
        if (thread.isEmpty()) {
            tasks.stop(id, token, "CANCELLED");
            return;
        }
        var source = snapshot(articleId);
        if (source == null) {
            tasks.stop(id, token, "CANCELLED");
            return;
        }
        String question = thread.get(0).getContent();
        String parent = thread.size() > 1 ? truncate(thread.get(1).getContent(), QUESTION_LIMIT) : null;
        var evidence = ReadingEvidence.select(source.text(), question + " " + Objects.toString(parent, ""));
        var request = new CommentReading.Question(truncate(source.title(), 300), question, parent, evidence);
        var reply = evidence.isEmpty() ? ReadReply.insufficient()
                : resolve(agent.answer(sign(CommentReading.ANSWER_PATH), request), evidence);
        String citations = json.writeValueAsString(reply.citations());
        transaction.executeWithoutResult(status -> {
            var task = tasks.lock(id);
            if (task == null || !token.equals(task.leaseToken())) return;
            var currentThread = visibleThread(id, task.articleId(), true);
            var currentSource = currentThread.isEmpty() ? null : snapshot(task.articleId());
            if (currentSource == null) {
                tasks.stop(id, token, "CANCELLED");
                return;
            }
            if (!Objects.equals(source.version(), currentSource.version())) {
                tasks.stop(id, token, "FAILED");
                return;
            }
            var comment = new ReviewDO();
            comment.setTextId(task.articleId());
            comment.setParentId(id);
            comment.setUserId(AI_USER_ID);
            comment.setStatus(ReviewStatus.NORMAL.getCode());
            comment.setContent(reply.text());
            if (reviews.insert(comment) != 1 || comment.getId() == null
                    || tasks.complete(id, token, comment.getId(), source.version(), citations) != 1) {
                throw new IllegalStateException("无法保存阅读回复");
            }
        });
    }

    private List<ReviewDO> visibleThread(int id, int articleId, boolean lock) {
        List<ReviewDO> thread = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        while (id != 0) {
            if (!seen.add(id)) return List.of();
            var comment = lock ? reviews.lockReview(id) : reviews.selectById(id);
            if (comment == null || !Objects.equals(articleId, comment.getTextId())
                    || !Objects.equals(ReviewStatus.NORMAL.getCode(), comment.getStatus())) return List.of();
            thread.add(comment);
            id = Objects.requireNonNullElse(comment.getParentId(), 0);
        }
        return thread;
    }

    private CommentReading.Snapshot snapshot(int articleId) {
        return data(articles.snapshot(articleId, sign(CommentReading.SNAPSHOT_PATH + "/" + articleId)));
    }

    private String sign(String scope) {
        return InternalTokenUtil.generateSignature(scope, secret);
    }

    private static <T> T data(CommonResult<T> response) {
        if (response == null || !response.isSuccess()) throw new IllegalStateException("阅读服务暂时不可用");
        return response.getData();
    }

    private static ReadReply resolve(CommonResult<CommentReading.Answer> response, List<CommentReading.Evidence> evidence) {
        var answer = data(response);
        if (answer == null || answer.insufficientEvidence() == null) {
            throw new IllegalStateException("阅读回复缺少必要字段");
        }
        if (answer.insufficientEvidence()) return ReadReply.insufficient();
        if (answer.answer() == null || answer.answer().isBlank() || answer.answer().length() > 1600
                || answer.citations() == null || answer.citations().isEmpty() || answer.citations().size() > 3) {
            throw new IllegalStateException("阅读回复缺少有效答案或出处");
        }
        var sources = evidence.stream().collect(Collectors.toMap(CommentReading.Evidence::paragraph, Function.identity()));
        var citations = answer.citations().stream().distinct().map(sources::get).toList();
        if (citations.stream().anyMatch(Objects::isNull)) throw new IllegalStateException("阅读回复引用了未提供的段落");
        return new ReadReply(answer.answer().strip(), citations);
    }

    private List<CommentReading.Evidence> decodeCitations(String citations) {
        if (citations == null) return List.of();
        try {
            return json.readValue(citations, new TypeReference<>() {});
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("无法读取评论出处", ex);
        }
    }

    private static String truncate(String text, int limit) {
        if (text == null || text.length() <= limit) return text;
        int end = Character.isLowSurrogate(text.charAt(limit)) ? limit - 1 : limit;
        return text.substring(0, end);
    }

    private record ReadReply(String text, List<CommentReading.Evidence> citations) {
        static ReadReply insufficient() {
            return new ReadReply("这篇文章的公开内容里没有足够依据回答这个问题。", List.of());
        }
    }
}
