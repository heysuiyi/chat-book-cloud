package com.putl.userservice.controller.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import fun.amireux.chat.book.minio.jackson.FileUrlSerializer;

import java.util.List;

public record FollowPage(List<Item> items, Integer nextCursor) {
    public record Item(@JsonIgnore int relationId, int userId, String username,
                       @JsonSerialize(using = FileUrlSerializer.class) String photo,
                       String profile, boolean following) {
    }
}
