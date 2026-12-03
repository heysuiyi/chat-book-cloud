package com.putl.userservice.controller.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import fun.amireux.chat.book.minio.jackson.FileUrlSerializer;

public record PublicUserProfile(Integer userId, String username,
                                @JsonSerialize(using = FileUrlSerializer.class) String photo,
                                String profile) {
}
