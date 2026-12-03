package com.putl.articleservice.controller.dto;

import lombok.Data;

import java.util.List;

@Data
public class TagMapBatchAddRequestDTO {
    private List<Integer> authorTagIds;
    private List<Integer> systemTagIds;
}
