package com.putl.agentservice.model.dto;

/** 本次请求允许读取的项目文件快照。路径相对于提交的项目根目录。 */
public record ProjectFile(String path, String text) {}
