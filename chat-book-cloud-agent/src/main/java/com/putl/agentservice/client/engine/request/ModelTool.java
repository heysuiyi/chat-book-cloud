package com.putl.agentservice.client.engine.request;

import com.fasterxml.jackson.databind.JsonNode;

/** 本轮可见的工具定义。审批方式、执行目标和私有参数不发给模型。 */
public record ModelTool(String name, String description, JsonNode parameters) {}
