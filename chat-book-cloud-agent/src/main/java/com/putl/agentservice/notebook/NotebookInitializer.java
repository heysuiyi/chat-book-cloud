package com.putl.agentservice.notebook;

import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.model.vo.NotebookSummary;

public interface NotebookInitializer {

    NotebookSummary initializeNotebook(String title, AgentSceneType initialScene);

}
