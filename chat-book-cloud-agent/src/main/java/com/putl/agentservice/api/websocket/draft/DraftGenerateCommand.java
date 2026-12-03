package com.putl.agentservice.api.websocket.draft;

import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import fun.amireux.chat.book.framework.websocket.domain.BaseMessage;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class DraftGenerateCommand extends BaseMessage {

    private GenerateDraftRequest data;

    public DraftGenerateCommand() {
        super(AgentStreamEventConstants.ARTIFACT_GENERATE);
    }
}
