package com.example.restaurant;

import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
class ApiExceptionHandler {
    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<MenuController.ApiResponse<Void>> badRequest(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(MenuController.ApiResponse.error(exception.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class})
    ResponseEntity<MenuController.ApiResponse<Void>> validation(Exception exception) {
        return ResponseEntity.badRequest().body(MenuController.ApiResponse.error("提交信息不完整或格式不正确"));
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<MenuController.ApiResponse<Void>> unavailable(IllegalStateException exception) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(MenuController.ApiResponse.error(exception.getMessage()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<MenuController.ApiResponse<Void>> status(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .body(MenuController.ApiResponse.error(exception.getReason()));
    }
}
