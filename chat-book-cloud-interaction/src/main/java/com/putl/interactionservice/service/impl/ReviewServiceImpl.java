package com.putl.interactionservice.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.CollectionUtils;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.putl.interactionservice.entity.ReviewDO;
import com.putl.interactionservice.enums.ReviewStatus;
import com.putl.interactionservice.mapper.ReviewMapper;
import com.putl.interactionservice.reading.CommentReadingService;
import com.putl.interactionservice.service.ReviewService;
import com.putl.interactionservice.service.UserFootService;
import com.putl.interactionservice.controller.vo.ReviewAdminStatsVO;
import com.putl.interactionservice.controller.vo.ReviewListVO;
import com.putl.interactionservice.controller.vo.ReviewVO;
import com.putl.userservice.api.UserClient;
import com.putl.userservice.api.dto.UserResult;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ReviewServiceImpl extends ServiceImpl<ReviewMapper, ReviewDO> implements ReviewService {
    private final ReviewMapper reviewMapper;
    private final UserClient userClient;
    private final UserFootService userFootService;
    private final CommentReadingService reading;

    @Override
    public List<ReviewListVO> getByArticleId(Integer articleId) {
        List<ReviewDO> dos = reviewMapper.selectList(Wrappers.<ReviewDO>lambdaQuery()
                .eq(ReviewDO::getTextId, articleId)
                .eq(ReviewDO::getStatus, ReviewStatus.NORMAL.getCode()));
        if (CollectionUtils.isEmpty(dos)) {
            return Collections.emptyList();
        }

        Map<Integer, UserResult> userMap = getUserMap(dos.stream().map(ReviewDO::getUserId).distinct().toList());

        Map<Integer, ReviewListVO> map = new HashMap<>();
        List<ReviewListVO> header = new ArrayList<>();

        List<ReviewListVO> allComments = dos.stream().map(item -> getReviewVO(item, userMap)).toList();
        reading.annotate(articleId, allComments, dos);

        for (ReviewListVO comment : allComments) {
            if (comment.getParentId() == 0) {
                header.add(comment);
            }
            map.put(comment.getId(), comment);
        }

        for (ReviewListVO comment : allComments) {
            if (comment.getParentId() != 0 && map.containsKey(comment.getParentId())) {
                map.get(comment.getParentId()).getChildren().add(comment);
            }
        }
        return header;
    }

    @Override
    @Transactional
    public boolean save(ReviewVO reviewVO) {
        String userId = UserContext.getUserId();
        if (userId == null) {
            throw new IllegalStateException("用户信息未找到，请重新登录");
        }
        Integer articleId = reviewVO.getArticleId();
        if (articleId == null || articleId <= 0) {
            throw new IllegalArgumentException("请选择要评论的文章");
        }
        int parentId = Objects.requireNonNullElse(reviewVO.getParentId(), 0);
        if (parentId != 0) {
            var parent = parentId > 0 ? reviewMapper.selectById(parentId) : null;
            // 楼内回复必须指向同一篇文章下仍可见的直接父评论。
            if (parent == null || !Objects.equals(parent.getTextId(), articleId)
                    || !Objects.equals(parent.getStatus(), ReviewStatus.NORMAL.getCode())) {
                throw new IllegalArgumentException("要回复的评论不存在或不可见");
            }
        }
        String mention = reviewVO.getMention();
        if (mention != null) {
            if (!"AI".equals(mention)) throw new IllegalArgumentException("未知的评论提及对象");
            reading.validateMention(reviewVO.getContent(), articleId, parentId);
        }
        ReviewDO bean = new ReviewDO();
        bean.setUserId(Integer.parseInt(userId));
        bean.setTextId(articleId);
        bean.setParentId(parentId);
        bean.setContent(reviewVO.getContent());
        // Seed historical statistics before the new review is visible to the aggregation query.
        userFootService.recordComment(bean.getTextId(), bean.getUserId());
        if (reviewMapper.insert(bean) == 1) {
            if (mention != null) reading.enqueue(bean);
            return true;
        }
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return false;
    }

    private ReviewListVO getReviewVO(ReviewDO item, Map<Integer, UserResult> userMap) {
        UserResult user = userMap.get(item.getUserId());
        ReviewListVO rspVO = new ReviewListVO();
        rspVO.setId(item.getId());
        rspVO.setArticleId(item.getTextId());
        rspVO.setContent(item.getContent());
        rspVO.setParentId(item.getParentId());
        rspVO.setCreateTime(item.getCreateTime());
        if (user != null) {
            rspVO.setUsername(user.getUsername());
            rspVO.setHeaderImg(user.getPhoto());
        }
        if (Objects.equals(item.getUserId(), CommentReadingService.AI_USER_ID)) {
            rspVO.setAi(true);
            rspVO.setUsername(CommentReadingService.AI_NAME);
        }
        rspVO.setChildren(new ArrayList<>());
        return rspVO;
    }

    // ==================== 后台评论治理 ====================

    @Override
    public IPage<ReviewVO> getAdminPage(Integer page, Integer size, Integer articleId,
            Integer userId, String keyword, Integer status,
            LocalDateTime startTime, LocalDateTime endTime) {
        LambdaQueryWrapper<ReviewDO> w = new LambdaQueryWrapper<>();
        w.eq(articleId != null, ReviewDO::getTextId, articleId);
        w.eq(userId != null, ReviewDO::getUserId, userId);
        w.eq(status != null, ReviewDO::getStatus, status);
        if (StringUtils.hasText(keyword)) {
            w.like(ReviewDO::getContent, keyword);
        }
        w.ge(startTime != null, ReviewDO::getCreateTime, startTime);
        w.le(endTime != null, ReviewDO::getCreateTime, endTime);
        w.orderByDesc(ReviewDO::getCreateTime, ReviewDO::getId);
        IPage<ReviewDO> result = reviewMapper.selectPage(new Page<>(page, size), w);
        Map<Integer, UserResult> userMap = getUserMap(result.getRecords().stream()
                .map(ReviewDO::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());
        Page<ReviewVO> pageResult = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        pageResult.setRecords(result.getRecords().stream().map(item -> toReviewVO(item, userMap)).toList());
        return pageResult;
    }

    @Override
    public ReviewAdminStatsVO getAdminStats() {
        return reviewMapper.selectAdminStats(ReviewStatus.NORMAL.getCode(), ReviewStatus.HIDDEN.getCode(),
                ReviewStatus.DELETED.getCode());
    }

    @Override
    @Transactional
    public ModerationResult deleteReview(int reviewId, Integer expectedStatus) {
        return changeReviewStatus(reviewId, expectedStatus, ReviewStatus.DELETED);
    }

    @Override
    @Transactional
    public ModerationResult hideReview(int reviewId) {
        return changeReviewStatus(reviewId, ReviewStatus.NORMAL.getCode(), ReviewStatus.HIDDEN);
    }

    @Override
    @Transactional
    public ModerationResult restoreReview(int reviewId) {
        return changeReviewStatus(reviewId, ReviewStatus.HIDDEN.getCode(), ReviewStatus.NORMAL);
    }

    private ModerationResult changeReviewStatus(int reviewId, Integer expectedStatus, ReviewStatus target) {
        ReviewDO review = reviewMapper.lockReview(reviewId);
        if (review == null) {
            return ModerationResult.NOT_FOUND;
        }
        Integer currentStatus = review.getStatus();
        if (target.getCode().equals(currentStatus)) {
            return ModerationResult.SUCCESS;
        }
        boolean moderatable = ReviewStatus.NORMAL.getCode().equals(currentStatus)
                || ReviewStatus.HIDDEN.getCode().equals(currentStatus);
        if (!moderatable || (expectedStatus != null && !expectedStatus.equals(currentStatus))) {
            return ModerationResult.CONFLICT;
        }

        var update = new ReviewDO();
        update.setId(reviewId);
        update.setStatus(target.getCode());
        update.setUpdateTime(LocalDateTime.now());
        return reviewMapper.updateById(update) == 1 ? ModerationResult.SUCCESS : ModerationResult.CONFLICT;
    }

    private Map<Integer, UserResult> getUserMap(List<Integer> userIds) {
        userIds = userIds.stream().filter(id -> id != null && id > 0).toList();
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Integer, UserResult> userMap = new HashMap<>();
        try {
            CommonResult<List<UserResult>> batchResult = userClient.getUsersByIds(userIds);
            if (batchResult != null && batchResult.getData() != null) {
                for (UserResult userResult : batchResult.getData()) {
                    userMap.put(userResult.getId(), userResult);
                }
            }
        } catch (Exception ignored) {
            return Collections.emptyMap();
        }
        return userMap;
    }

    private ReviewVO toReviewVO(ReviewDO item, Map<Integer, UserResult> userMap) {
        ReviewVO vo = new ReviewVO();
        vo.setId(item.getId());
        vo.setArticleId(item.getTextId());
        vo.setUserId(item.getUserId());
        vo.setParentId(item.getParentId());
        vo.setContent(item.getContent());
        vo.setStatus(item.getStatus());
        vo.setCreateTime(item.getCreateTime());
        UserResult user = userMap.get(item.getUserId());
        if (user != null) {
            vo.setUsername(user.getUsername());
            vo.setHeaderImg(user.getPhoto());
        }
        if (Objects.equals(item.getUserId(), CommentReadingService.AI_USER_ID)) {
            vo.setUsername(CommentReadingService.AI_NAME);
        }
        return vo;
    }
}
