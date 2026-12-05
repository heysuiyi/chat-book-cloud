package com.putl.agentservice.model.vo;

import com.putl.articleservice.api.dto.DraftDetailDTO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DraftReadObservationTest {

    @Test
    void capsDraftExcerptWithoutSplittingASurrogatePair() {
        String prefix = "文".repeat(11_999);
        var read = DraftReadObservation.from(DraftDetailDTO.builder()
                .draftId(24).currentVersionNo(4).content(prefix + "😀尾部").build());

        assertEquals(DraftReadObservation.Status.PARTIAL, read.status());
        assertEquals(prefix, read.excerpt());
        assertEquals(0, read.startOffset());
        assertEquals(11_999, read.endOffset());
    }
}
