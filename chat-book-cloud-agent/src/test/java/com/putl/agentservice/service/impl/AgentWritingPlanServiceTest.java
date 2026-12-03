package com.putl.agentservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.ConfirmWritingPlanRequest;
import com.putl.agentservice.model.dto.UpdateWritingPlanRequest;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.model.vo.WritingPlan;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentWritingPlanServiceTest {

    private final AgentSessionMapper mapper = mock(AgentSessionMapper.class);
    private final AgentWritingPlanService service = new AgentWritingPlanService(mapper);
    private final WritingPlan plan = new WritingPlan("写作目标", "读者", List.of("第一节"), null, null, null);

    @BeforeAll
    static void initializeMapperMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "plan-test"),
                AgentSessionDO.class);
    }

    @Test
    void confirmsOnlyTheCurrentVersionAndFreezesItForDraftGeneration() {
        AgentSessionDO session = session(NotebookMode.CHAT, 3, plan);
        when(mapper.selectById(11)).thenReturn(session);
        when(mapper.update(isNull(), any())).thenReturn(1);

        assertThrows(IllegalArgumentException.class, () -> service.requireConfirmedPlan(session, 3));
        assertThrows(IllegalArgumentException.class, () -> service.confirm(new ConfirmWritingPlanRequest(11, 2), "7"));
        assertEquals(new WritingNotebook(NotebookMode.WRITING, 3, plan),
                service.confirm(new ConfirmWritingPlanRequest(11, 3), "7"));

        session.setNotebookMode(NotebookMode.WRITING);
        assertEquals(plan, service.requireConfirmedPlan(session, 3));
        assertThrows(IllegalArgumentException.class, () -> service.requireConfirmedPlan(session, 2));
        assertThrows(IllegalArgumentException.class, () -> service.save(new UpdateWritingPlanRequest(11, 3, plan), "7"));
        assertThrows(IllegalArgumentException.class, () -> service.requireOwnedSession(11, "8"));
    }

    @Test
    void staleChatProposalReturnsThePlanSavedByTheUser() {
        AgentSessionDO old = session(NotebookMode.CHAT, 2, plan);
        WritingPlan edited = new WritingPlan("用户修改", "", null, null, null, null);
        when(mapper.update(isNull(), any())).thenReturn(0);
        when(mapper.selectById(11)).thenReturn(session(NotebookMode.CHAT, 3, edited));

        assertEquals(new WritingNotebook(NotebookMode.CHAT, 3, edited), service.propose(old,
                new WritingPlan("模型旧结果", "", null, null, null, null)));
    }

    @Test
    void savesManualEditsAsANewVersion() {
        when(mapper.selectById(11)).thenReturn(session(NotebookMode.CHAT, 0, null));
        when(mapper.update(isNull(), any())).thenReturn(1);

        assertEquals(new WritingNotebook(NotebookMode.CHAT, 1, plan),
                service.save(new UpdateWritingPlanRequest(11, 0, plan), "7"));
    }

    private AgentSessionDO session(NotebookMode mode, int version, WritingPlan content) {
        return AgentSessionDO.builder().id(11).userId(7).notebookMode(mode).planVersion(version)
                .writingPlan(JsonUtil.toJsonString(content)).build();
    }
}
