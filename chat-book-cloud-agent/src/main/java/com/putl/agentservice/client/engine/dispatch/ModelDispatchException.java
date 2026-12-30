package com.putl.agentservice.client.engine.dispatch;

public class ModelDispatchException extends IllegalStateException {
    public enum Code {
        MODEL_QUEUE_FULL("模型请求较多，请稍后重试"),
        MODEL_QUEUE_TIMEOUT("等待模型超时，请稍后重试"),
        MODEL_CONTEXT_LIMIT("内容超出模型上下文窗口，请缩短对话或减少本次资料"),
        MODEL_PAYMENT_REQUIRED("当前模型渠道的可用额度不足，请切换模型或联系管理员检查计费状态"),
        MODEL_ROUTE_UNAVAILABLE("所选任务没有可用模型"),
        MODEL_DIRECTORY_NOT_READY("渠道目录尚未发布或暂不可读，请联系管理员"),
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
