package com.putl.agentservice.editor;

import com.putl.agentservice.model.dto.EditorAssistRequest;
import com.putl.agentservice.model.vo.EditorAssistResponse;

public interface EditorAssistService {

    EditorAssistResponse assist(String userId, EditorAssistRequest request);
}
