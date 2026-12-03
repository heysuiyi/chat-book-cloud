package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ArticleAiRequest;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.vo.AiInvocationResult;

import java.util.function.Consumer;

/**
 * 单次模型请求的厂商适配契约。适配器负责凭证、请求编码及响应解码。
 * 调用方负责选择任务、解析文章数据以及处理业务写入。
 */
public interface ArticleModelProvider {

    /**
     * 返回适配器在配置中使用的唯一标识。
     *
     * @return 小写厂商标识
     */
    String id();

    /**
     * 发起一次同步请求。
     *
     * @param request 已包含模型、系统提示词及消息的请求
     * @return 完整模型文本及厂商可提供的调用统计
     * @throws RuntimeException 请求失败或厂商响应无法读取
     */
    AiInvocationResult<String> execute(ArticleAiRequest request);

    /**
     * 在当前线程消费厂商响应流，按到达顺序推送文本增量。
     * 增量可用于预览，成功返回时仍提供完整文本供任务解析。
     *
     * @param request 已包含模型、系统提示词及消息的请求
     * @param chunkConsumer 接收增量文本的非空回调
     * @param control 本次请求的取消信号，允许适配器关闭正在读取的响应
     * @return 完整模型文本及厂商可提供的调用统计
     * @throws StreamingCancelledException 流式请求已取消
     * @throws RuntimeException 请求失败或厂商响应无法读取
     */
    AiInvocationResult<String> executeStream(ArticleAiRequest request,
                                             Consumer<String> chunkConsumer,
                                             StreamingControl control);
}
