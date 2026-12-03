package com.putl.agentservice.client.engine;

import com.putl.agentservice.client.engine.request.ArticleAiRequest;
/**
 * 单个文章任务的提示词构造和结果解析契约。
 * Runtime 决定采用哪个任务，执行引擎使用本契约连接任务与模型供应商。
 *
 * @param <T> 最终业务结果类型
 */
public interface ArticleAiTask<T> {

    /**
     * 获取任务代码标识
     *
     * @return 任务的唯一标识符
     */
    String taskCode();

    /**
     * 将本轮任务上下文转换为一次模型请求。任务负责填充系统提示词和消息，
     * 请求所需的网络凭证由厂商适配器提供。
     *
     * @param context 调用方准备的本轮上下文
     * @return 包含模型和提示词的请求
     */
    ArticleAiRequest createRequest(ArticleAiContext context);

    /**
     * 解析一次请求的完整响应。任务可以提供业务降级策略，
     * 无法恢复的解析错误应交给调用方处理。
     *
     * @param rawText 单次模型请求返回的完整原始文本
     * @return 解析后的业务结果
     */
    T parseResponse(String rawText);

    /**
     * 判断当前任务是否支持流式输出
     *
     * @return true表示支持流式输出，false表示不支持
     */
    default boolean supportsStreaming() {
        return false;
    }
}
