package com.putl.interactionservice.service;

import com.putl.interactionservice.mapper.SitePageViewMapper;
import com.putl.interactionservice.mapper.SitePageViewMapper.DailyPage;
import com.putl.interactionservice.mapper.SitePageViewMapper.DailyVisitors;
import com.putl.interactionservice.service.SitePageViewService.Day;
import com.putl.interactionservice.service.SitePageViewService.Page;
import com.putl.interactionservice.service.SitePageViewService.PageCount;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class SitePageViewServiceTest {

    @Test
    void combinesPageTotalsAndFillsCalendarDaysWithNoVisits() {
        SitePageViewMapper mapper = mock(SitePageViewMapper.class);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        LocalDate first = today.minusDays(6);
        when(mapper.findRange(first, today)).thenReturn(List.of(
                new DailyPage(first, "Home", 4),
                new DailyPage(today, "Home", 5),
                new DailyPage(today, "Article", 3)
        ));

        when(mapper.findDailyVisitors(first, today)).thenReturn(List.of(
                new DailyVisitors(first, 2),
                new DailyVisitors(today, 2)
        ));
        when(mapper.countUniqueVisitors(first, today)).thenReturn(3L);

        var stats = new SitePageViewService(mapper).stats(7);

        assertEquals(12, stats.total());
        assertEquals(8, stats.today());
        assertEquals(2, stats.todayUniqueVisitors());
        assertEquals(3, stats.uniqueVisitors());
        assertEquals(7, stats.daily().size());
        assertEquals(new Day(first.toString(), 4, 2), stats.daily().get(0));
        assertEquals(new Day(first.plusDays(1).toString(), 0, 0), stats.daily().get(1));
        assertEquals(new Day(today.toString(), 8, 2), stats.daily().get(6));
        assertEquals(List.of(new PageCount("Home", 9), new PageCount("Article", 3)), stats.pages());
    }

    @Test
    void countsAllPageViewsAndOnlyTracksValidVisitorIdentifiers() {
        SitePageViewMapper mapper = mock(SitePageViewMapper.class);
        SitePageViewService service = new SitePageViewService(mapper);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        String visitor = "4dd33ba041dc2b08015386c73dc6ca26";

        service.record(Page.Home, visitor);
        service.record(Page.Home, null);
        service.record(Page.Home, "invalid visitor");

        verify(mapper, times(3)).increment(today, "Home");
        byte[] hash = HexFormat.of().parseHex("98e83214026787af0afc8bcb5789f6e9c99146ab8a8ec0878643472f71bbf499");
        verify(mapper).recordVisitor(today, hash);
        verifyNoMoreInteractions(mapper);
    }
}
