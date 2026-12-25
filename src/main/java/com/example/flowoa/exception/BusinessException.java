package com.example.flowoa.exception;

/**
 * 业务规则异常。由 MVC 异常处理器转换为友好的提示消息。
 */
public class BusinessException extends RuntimeException {

    public BusinessException(String message) {
        super(message);
    }
}
