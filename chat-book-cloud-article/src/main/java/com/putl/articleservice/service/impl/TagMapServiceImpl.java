package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.controller.vo.SystemTagVO;
import com.putl.articleservice.controller.vo.TagMapVO;
import com.putl.articleservice.enums.TagSource;
import com.putl.articleservice.enums.TagStatus;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleAuthorTagRelMapper;
import com.putl.articleservice.mapper.ArticleSystemTagRelMapper;
import com.putl.articleservice.mapper.AuthorTagMapper;
import com.putl.articleservice.mapper.AuthorTagSystemTagMapMapper;
import com.putl.articleservice.mapper.SystemTagMapper;
import com.putl.articleservice.mapper.dto.MappedSystemTag;
import com.putl.articleservice.mapper.dto.TagRelationCountDTO;
import com.putl.articleservice.mapper.entity.AuthorTagDO;
import com.putl.articleservice.mapper.entity.AuthorTagSystemTagMapDO;
import com.putl.articleservice.mapper.entity.SystemTagDO;
import com.putl.articleservice.service.TagMapService;
import com.putl.articleservice.utils.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TagMapServiceImpl implements TagMapService {

    private static final BigDecimal DEFAULT_CONFIDENCE = new BigDecimal("1.00");

    private final AuthorTagMapper authorTagMapper;
    private final SystemTagMapper systemTagMapper;
    private final AuthorTagSystemTagMapMapper authorTagSystemTagMapMapper;
    private final ArticleAuthorTagRelMapper articleAuthorTagRelMapper;
    private final ArticleSystemTagRelMapper articleSystemTagRelMapper;

    @Override
    public PageResult<TagMapVO> getPage(Integer pageNo, Integer pageSize, String keyword, Boolean mapped) {
        String search = StringUtils.hasText(keyword) ? keyword.trim() : null;
        Page<AuthorTagDO> page = authorTagMapper.selectMappingPage(
                new Page<>(pageNo, pageSize), search, mapped);
        return new PageResult<>(toTagMapVOs(page.getRecords()), page.getTotal());
    }

    @Override
    @Transactional
    public void updateMappings(Integer authorTagId, List<Integer> systemTagIds, boolean syncArticles) {
        if (authorTagId == null) {
            throw new BusinessException(400, "authorTagId 不能为空");
        }
        AuthorTagDO authorTag = authorTagMapper.selectById(authorTagId);
        if (authorTag == null) {
            throw new BusinessException(404, "作者标签不存在");
        }

        List<Integer> distinctSystemTagIds = systemTagIds == null ? Collections.emptyList() : systemTagIds.stream().distinct().toList();
        if (!distinctSystemTagIds.isEmpty()) {
            validateActiveSystemTags(distinctSystemTagIds);
        }

        authorTagSystemTagMapMapper.deleteByAuthorTagId(authorTagId);
        if (!distinctSystemTagIds.isEmpty()) {
            List<AuthorTagSystemTagMapDO> mappings = distinctSystemTagIds.stream()
                    .map(systemTagId -> AuthorTagSystemTagMapDO.builder()
                            .authorTagId(authorTagId)
                            .systemTagId(systemTagId)
                            .source(TagSource.ADMIN.name())
                            .confidence(DEFAULT_CONFIDENCE)
                            .status(TagStatus.ACTIVE.name())
                            .build())
                    .toList();
            authorTagSystemTagMapMapper.insertBatch(mappings);
        }
        if (syncArticles) {
            batchApply(List.of(authorTagId));
        }
    }

    @Override
    @Transactional
    public void batchAddMappings(List<Integer> authorTagIds, List<Integer> systemTagIds) {
        if (authorTagIds == null || authorTagIds.isEmpty() || systemTagIds == null || systemTagIds.isEmpty()) {
            throw new BusinessException(400, "请选择作者标签和系统标签");
        }

        List<Integer> distinctAuthorTagIds = authorTagIds.stream().distinct().toList();
        long activeAuthorTags = authorTagMapper.selectCount(new LambdaQueryWrapper<AuthorTagDO>()
                .in(AuthorTagDO::getId, distinctAuthorTagIds)
                .eq(AuthorTagDO::getStatus, TagStatus.ACTIVE.name()));
        if (activeAuthorTags != distinctAuthorTagIds.size()) {
            throw new BusinessException(400, "部分作者标签不存在或已禁用");
        }
        List<Integer> distinctSystemTagIds = systemTagIds.stream().distinct().toList();
        validateActiveSystemTags(distinctSystemTagIds);

        authorTagSystemTagMapMapper.addMappings(distinctAuthorTagIds, distinctSystemTagIds);
        batchApply(distinctAuthorTagIds);
    }

    private void validateActiveSystemTags(List<Integer> systemTagIds) {
        long activeSystemTags = systemTagMapper.selectCount(new LambdaQueryWrapper<SystemTagDO>()
                .in(SystemTagDO::getId, systemTagIds)
                .eq(SystemTagDO::getStatus, TagStatus.ACTIVE.name()));
        if (activeSystemTags != systemTagIds.size()) {
            throw new BusinessException(400, "部分系统标签不存在或已禁用");
        }
    }

    @Override
    @Transactional
    public SyncResult batchApply(List<Integer> authorTagIds) {
        if (authorTagIds == null || authorTagIds.isEmpty()) {
            return new SyncResult(0, 0);
        }
        List<Integer> distinctAuthorTagIds = authorTagIds.stream().distinct().toList();
        int removed = articleSystemTagRelMapper.deleteAutoByMappedAuthorTagIds(distinctAuthorTagIds);
        int rebuilt = articleSystemTagRelMapper.insertAutoByMappedAuthorTagIds(distinctAuthorTagIds);
        return new SyncResult(removed, rebuilt);
    }

    private List<TagMapVO> toTagMapVOs(List<AuthorTagDO> authorTags) {
        if (authorTags == null || authorTags.isEmpty()) {
            return Collections.emptyList();
        }
        List<Integer> authorTagIds = authorTags.stream().map(AuthorTagDO::getId).toList();
        Map<Integer, Long> articleCountMap = articleAuthorTagRelMapper.countByAuthorTagIds(authorTagIds).stream()
                .collect(Collectors.toMap(TagRelationCountDTO::getTagId, TagRelationCountDTO::getArticleCount, (left, right) -> left));

        Map<Integer, List<SystemTagVO>> systemTagsByAuthorTagId = authorTagSystemTagMapMapper
                .selectMappedSystemTags(authorTagIds).stream()
                .collect(Collectors.groupingBy(MappedSystemTag::getAuthorTagId,
                        Collectors.mapping(tag -> SystemTagVO.builder()
                                .id(tag.getId())
                                .name(tag.getName())
                                .code(tag.getCode())
                                .dimension(tag.getDimension())
                                .description(tag.getDescription())
                                .status(tag.getStatus())
                                .sort(tag.getSort())
                                .recommendWeight(tag.getRecommendWeight())
                                .build(), Collectors.toList())));

        return authorTags.stream()
                .map(authorTag -> TagMapVO.builder()
                        .authorTagId(authorTag.getId())
                        .authorTagName(authorTag.getName())
                        .articleCount(articleCountMap.getOrDefault(authorTag.getId(), 0L))
                        .systemTags(systemTagsByAuthorTagId.getOrDefault(authorTag.getId(), Collections.emptyList()))
                        .build())
                .toList();
    }
}
