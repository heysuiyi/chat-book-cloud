package com.putl.articleservice.service;

import com.putl.articleservice.controller.vo.FollowedTopicVO;
import com.putl.articleservice.controller.vo.ReaderTopicOptionVO;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ReaderTopicFollowMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ReaderTopicFollowService {

    private final ReaderTopicFollowMapper follows;

    public List<FollowedTopicVO> listFollowedTopics(int userId) {
        return follows.listActive(userId);
    }

    public List<ReaderTopicOptionVO> listTopicOptions(int userId) {
        return follows.listOptions(userId);
    }

    @Transactional
    public void followTopic(int userId, int topicId) {
        validateTopicId(topicId);
        if (follows.lockFollowableTopic(topicId) == null) {
            throw new BusinessException(404, "可关注的主题不存在");
        }
        follows.add(userId, topicId);
    }

    public void unfollowTopic(int userId, int topicId) {
        validateTopicId(topicId);
        follows.remove(userId, topicId);
    }

    private void validateTopicId(int topicId) {
        if (topicId <= 0) {
            throw new IllegalArgumentException("无效的主题 ID");
        }
    }
}
