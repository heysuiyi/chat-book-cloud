package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ModelRequest;

import java.util.Locale;

/** 仅识别请求阶段明确拒绝协议参数的错误。错误正文可能包含用户资料，禁止向外传递。 */
public final class UnsupportedFormatException extends IllegalStateException {
    private UnsupportedFormatException() { super("上游不支持请求的输出格式"); }

    static void check(ModelRequest request, int status, String body) {
        if (!request.isNativeFormat() || (status != 400 && status != 422)) return;
        String error = body.toLowerCase(Locale.ROOT);
        boolean field = request.getTools().isEmpty()
                ? error.contains("json_schema") || error.contains("responsejsonschema") || error.contains("output_config.format")
                    || error.contains("text.format") || error.contains("structured output") || error.contains("response_format")
                : error.contains("tools") || error.contains("tool_choice") || error.contains("tool calling")
                    || error.contains("function calling") || error.contains("parallel_tool_calls");
        if (field && rejectsParameter(error)) throw new UnsupportedFormatException();
    }

    static boolean rejectsParameter(String error) {
        return error.contains("not support") || error.contains("unsupported")
                || error.contains("unknown parameter") || error.contains("unknown field")
                || error.contains("unknown name") && error.contains("cannot find field")
                || error.contains("unrecognized request argument") || error.contains("extra inputs are not permitted");
    }
}
