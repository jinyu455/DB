package com.shop.exception;

/** 可由命令行直接展示的业务错误。 */
public class BizException extends RuntimeException {
    public BizException(String message) { super(message); }
    public BizException(String message, Throwable cause) { super(message, cause); }
}