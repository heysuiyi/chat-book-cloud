package com.putl.userservice.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record FollowingPage(List<Item> items) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(Integer userId) {}
}
