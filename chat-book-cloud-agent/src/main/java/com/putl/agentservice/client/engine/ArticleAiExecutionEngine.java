package com.putl.agentservice.client.engine;

import com.putl.agentservice.model.vo.AiInvocationResult;

import java.util.function.Consumer;

/**
 * 文章任务的单步执行契约。一次执行构造一个请求，调用一个厂商适配器，
 * 并在获得完整响应后解析业务结果。多步编排和持久化由上层负责。
 */
public interface ArticleAiExecutionEngine {

    /**
     * 同步执行任务并返回完整业务结果。
     *
     * @param task 请求构造及响应解析策略
     * @param context 当前任务的输入
     * @param <T> 解析后的结果类型
     * @return 解析结果及本次模型调用统计
     */
    default <T> AiInvocationResult<T> execute(ArticleAiTask<T> task, ArticleAiContext context) {
        return execute(task, context, null, StreamingControl.noop());
    }

    /**
     * 流式执行任务，调用方通过回调接收文本增量。
     *
     * @param task 支持流式执行的任务
     * @param context 当前任务的输入
     * @param chunkConsumer 增量回调，为空时使用同步请求
     * @param <T> 解析后的结果类型
     * @return 解析结果及本次模型调用统计
     */
    default <T> AiInvocationResult<T> execute(ArticleAiTask<T> task,
                                              ArticleAiContext context,
                                              Consumer<String> chunkConsumer) {
        return execute(task, context, chunkConsumer, StreamingControl.noop());
    }

    /**
     * 在一次模型调用中收集文本并解析最终结果。增量可能已发出后才发生
     * 请求或解析失败，调用方应以返回的结果作为成功依据。
     *
     * @param task 请求构造及响应解析策略
     * @param context 当前任务的输入
     * @param chunkConsumer 增量回调，为空时使用同步请求
     * @param streamingControl 取消信号。流式请求可在读取过程中取消，
     *                         同步请求在调用前和返回后检查取消状态
     * @param <T> 解析后的结果类型
     * @return 解析结果及本次模型调用统计
     * @throws IllegalArgumentException 任务不支持流式输出但传入了增量回调
     * @throws StreamingCancelledException 本次任务已取消
     * @throws RuntimeException 请求失败或任务无法解析完整响应
     */
    <T> AiInvocationResult<T> execute(ArticleAiTask<T> task,
                                      ArticleAiContext context,
                                      Consumer<String> chunkConsumer,
                                      StreamingControl streamingControl);
}
