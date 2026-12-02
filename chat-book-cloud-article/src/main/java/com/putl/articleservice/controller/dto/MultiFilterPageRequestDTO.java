package com.putl.articleservice.controller.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 多条件筛选分页请求参数
 */
@Data
@Schema(description = "多条件筛选分页请求参数")
public class MultiFilterPageRequestDTO extends PageRequestDTO {

    @Schema(description = "内容类型：0-学习/教程 1-实战/项目")
    private Integer contentType;

    @Schema(description = "分类 ID")
    private Integer category;

    @Size(max = 20)
    @Schema(description = "板块包含的分类 ID")
    private List<Integer> categories;

    @Size(max = 100)
    @Schema(description = "匹配标题或摘要的关键词")
    private String keyword;

    @Schema(description = "作者标签名称")
    private String authorTagName;
}
