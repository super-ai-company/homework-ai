package com.homework.api.ai;

public class AiException extends RuntimeException {
    public final String type;
    public AiException(String type) { super("模型调用失败：" + type); this.type = type; }
}
