package com.putl.agentservice.model.vo;



/** 工具只暴露当前已采用版的有界正文和来源。 */
public record DraftReadObservation(Status status, Integer draftId, Integer versionNo,
                                   String title, String summary, String excerpt, int startOffset, int endOffset) {

    public enum Status {
        FOUND, PARTIAL, UNAVAILABLE
    }
}
