package com.putl.agentservice.model.vo;

import com.putl.agentservice.runtime.resource.ProjectResourceReader.ReadResult;

import java.util.List;

/** 冻结目录和此前的真实读取结果，正文只在读取成功后进入上下文。 */
public record ProjectReadTurn(String instruction, List<String> paths, List<ReadResult> observations, int decisionsLeft) {
    public record Decision(Action action, Selection read) {
    }

    public record Selection(String path, String expectedVersion, Integer startOffset, Integer endOffset) {
    }

    public enum Action {
        READ, FINISH, INSUFFICIENT
    }
}
