package com.putl.articleservice.utils;

import org.springframework.util.StringUtils;

public final class TagNameUtils {

    private TagNameUtils() {
    }

    public static String cleanAuthorTagName(String rawTag) {
        return StringUtils.hasText(rawTag) ? rawTag.trim().replaceAll("\\s+", " ") : "";
    }
}
