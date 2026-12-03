package com.putl.articleservice.controller.vo;

import java.time.LocalDate;
import java.util.List;

public record CreatorDashboardVO(
        Totals totals,
        List<DailyArticles> dailyArticles,
        List<RankedArticle> topArticles
) {
    public record Totals(long articleCount, long viewCount, long commentCount, long praiseCount, long collectCount) {
    }

    public record DailyArticles(LocalDate date, long articleCount) {
    }

    public record RankedArticle(int articleId, String title, long viewCount) {
    }
}
