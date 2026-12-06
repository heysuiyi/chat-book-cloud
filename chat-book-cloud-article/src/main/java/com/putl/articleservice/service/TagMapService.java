package com.putl.articleservice.service;

import com.putl.articleservice.controller.vo.TagMapVO;
import com.putl.articleservice.utils.PageResult;

import java.util.List;

public interface TagMapService {

    PageResult<TagMapVO> getPage(Integer pageNo, Integer pageSize, String keyword, Boolean mapped);

    void updateMappings(Integer authorTagId, List<Integer> systemTagIds, boolean syncArticles);

    void batchAddMappings(List<Integer> authorTagIds, List<Integer> systemTagIds);

    SyncResult batchApply(List<Integer> authorTagIds);

    record SyncResult(int removedRelations, int rebuiltRelations) {}
}
