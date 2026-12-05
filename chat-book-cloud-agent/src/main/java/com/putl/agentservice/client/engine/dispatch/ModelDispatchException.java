package com.putl.agentservice.client.engine.dispatch;

public class ModelDispatchException extends IllegalStateException {
    public enum Code {
        MODEL_QUEUE_FULL("模型请求较多，请稍后重试"),
        MODEL_QUEUE_TIMEOUT("等待模型超时，请稍后重试"),
        MODEL_ROUTE_UNAVAILABLE("所选任务没有可用模型"),
        MODEL_EXECUTOR_UNAVAILABLE("模型执行服务暂不可用，请稍后重试");

        private final String message;

        Code(String message) {
            this.message = message;
        }
    }

    private final Code code;

    public ModelDispatchException(Code code) {
        super(code.message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
