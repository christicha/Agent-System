package com.kama.jchatmind.exception;

import com.kama.jchatmind.model.common.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.io.IOException;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {
    /**
     * 捕获业务异常，错误信息返回给前端
     */
    @ExceptionHandler(BizException.class)
    public ApiResponse<Void> handleBizException(BizException e) {
        return ApiResponse.error(e.getMessage());
    }

    /**
     * 处理 404 错误
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<?> handle404(NoResourceFoundException e) {
        return ResponseEntity.notFound().build();
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> handleResponseStatusException(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).build();
    }

    /**
     * SSE 长连接超时或客户端断开属于正常连接生命周期，响应通常已经提交，
     * 此时不能再尝试写入普通 JSON。
     */
    @ExceptionHandler({
            AsyncRequestTimeoutException.class,
            AsyncRequestNotUsableException.class
    })
    public void handleAsyncRequestLifecycleException(Exception e) {
        log.debug("Async request ended because the client disconnected: {}", e.getClass().getSimpleName());
    }

    @ExceptionHandler(IOException.class)
    public void handleIOException(IOException e) {
        if (isClientDisconnect(e)) {
            log.debug("Client disconnected before response was fully written: {}", e.getMessage());
            return;
        }
        log.error("IO error while writing response", e);
    }

    private boolean isClientDisconnect(IOException e) {
        String message = e.getMessage();
        if (message == null) {
            return false;
        }
        return message.contains("Broken pipe")
                || message.contains("Connection reset")
                || message.contains("你的主机中的软件中止了一个已建立的连接")
                || message.contains("远程主机强迫关闭了一个现有的连接");
    }

    /**
     * 捕获所有未处理的异常, 对前端不返回错误信息
     */
    @ExceptionHandler(Exception.class)
    public ApiResponse<Void> handleException(Exception e) {
        log.error("服务器内部错误", e);
        return ApiResponse.error("服务器内部错误");
    }
}
