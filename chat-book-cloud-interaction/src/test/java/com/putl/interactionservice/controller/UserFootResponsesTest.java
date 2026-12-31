package com.putl.interactionservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.interactionservice.api.dto.NotificationVO;
import com.putl.interactionservice.api.dto.UserFootListVO;
import com.putl.interactionservice.api.dto.UserFootVO;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class UserFootResponsesTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test
    void sharedResponsesPreserveInteractionFieldsAndNotificationDates() throws Exception {
        var foot = json.readValue("""
                {"articleId":3,"userId":7,"praiseStat":1,"collectStat":0,"viewCount":2150000000}
                """, UserFootVO.class);
        assertThat(foot).isEqualTo(new UserFootVO(3, 7, 1, 0, 2150000000L));
        var stats = new UserFootListVO(3, 7, 12L, 23L, 45L, 67L);
        assertThat(json.readValue(json.writeValueAsBytes(stats), UserFootListVO.class)).isEqualTo(stats);
        var notification = NotificationVO.builder().id(1).createTime(LocalDateTime.of(2026, 1, 2, 3, 4, 5)).build();
        String body = json.writeValueAsString(notification);
        assertThat(body).contains("2026-01-02 03:04:05");
        assertThat(json.readValue(body, NotificationVO.class)).isEqualTo(notification);
    }
}
