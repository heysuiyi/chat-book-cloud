package com.putl.interactionservice.service;

import com.putl.interactionservice.api.dto.HistoryIds;
import com.baomidou.mybatisplus.extension.service.IService;
import com.putl.articleservice.api.dto.ArticleListVO;
import com.putl.interactionservice.entity.UserFootDO;
import com.putl.interactionservice.controller.vo.NotificationVO;
import com.putl.interactionservice.controller.vo.HistoryPageVO;
import com.putl.interactionservice.controller.vo.UserFootListVO;
import com.putl.interactionservice.controller.vo.UserFootVO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;

import java.util.List;

public interface UserFootService extends IService<UserFootDO> {
    boolean addBrowse(Integer articleId, Integer userId);
    long addBrowseAndGetViewCount(Integer articleId, Integer userId);
    int updateCollection(Integer articleId, Integer userId);
    List<Integer> getCollectedArticleIds(Integer userId);
    int updateComment(Integer articleId, Integer userId);
    void recordComment(Integer articleId, Integer userId);
    int updatePraise(Integer articleId, Integer userId);
    UserFootVO getUserFoot(Integer articleId, Integer userId);
    UserFootListVO getUserFootList(Integer articleId);
    List<UserFootListVO> getUserFootListByArticleIds(List<Integer> articleIds);
    CommonResult<List<ArticleListVO>> getHistory(Integer userId, Integer page, Integer size);
    HistoryIds getHistoryIds(Integer userId, Integer page, Integer size);
    CommonResult<HistoryPageVO> getHistoryPage(Integer userId, Integer page, Integer size);
    List<NotificationVO> getNotifications(int userId);
}
