package com.putl.articleservice.controller;

import com.putl.articleservice.controller.vo.CreatorDashboardVO;
import com.putl.articleservice.service.CreatorDashboardService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class CreatorDashboardControllerTest {
    @Test
    void publicActivityOnlyExposesPublishedCountsAndCalendar() throws Exception {
        var service = mock(CreatorDashboardService.class);
        when(service.getDashboard(23)).thenReturn(Optional.of(new CreatorDashboardVO(
                new CreatorDashboardVO.Totals(7, 44, 9, 8, 12),
                List.of(new CreatorDashboardVO.DailyArticles(LocalDate.of(2026, 1, 1), 2)),
                List.of(new CreatorDashboardVO.RankedArticle(10, "作品", 44)))));

        MockMvcBuilders.standaloneSetup(new CreatorDashboardController(service)).build()
                .perform(get("/article/creator/activity").param("userId", "23"))
                .andExpect(jsonPath("$.data.articleCount").value(7))
                .andExpect(jsonPath("$.data.viewCount").value(44))
                .andExpect(jsonPath("$.data.praiseCount").value(8))
                .andExpect(jsonPath("$.data.dailyArticles[0].articleCount").value(2))
                .andExpect(jsonPath("$.data.topArticles").doesNotExist())
                .andExpect(jsonPath("$.data.collectCount").doesNotExist());
    }
}
