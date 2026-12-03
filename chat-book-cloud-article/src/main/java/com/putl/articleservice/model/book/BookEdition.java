package com.putl.articleservice.model.book;

import java.util.Map;

/** 已冻结版本的回执。sha256 对应下载接口返回的 Markdown UTF-8 字节。 */
public record BookEdition(String editionId, String formatVersion, String sha256, BookManuscript manuscript,
                          Map<String, String> termRevisions) {
}
