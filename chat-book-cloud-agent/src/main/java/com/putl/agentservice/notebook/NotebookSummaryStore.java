package com.putl.agentservice.notebook;

import com.putl.agentservice.model.vo.NotebookSummary;

public interface NotebookSummaryStore {

    NotebookSummary getNotebook(Integer sessionId);

    void cacheNotebook(Integer sessionId, NotebookSummary notebookSummary);

    void saveNotebook(Integer sessionId, NotebookSummary notebookSummary);
}
