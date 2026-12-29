package com.putl.agentservice.tool;

/** 仅用于创建审批记录之前已确认的版本冲突。提示可以直接交给作者。 */
public final class ApprovalConflict extends IllegalArgumentException {
    ApprovalConflict(String message) {
        super(message);
    }
}
