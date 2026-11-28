package com.personaos.infra;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 仅处理显式业务异常；保留各既有 Controller 的异常契约。 */
@RestControllerAdvice
public class ApiProblemAdvice {
  @ExceptionHandler(ApiProblemException.class)
  public ResponseEntity<Map<String, Object>> problem(ApiProblemException error) {
    return ResponseEntity.status(error.status())
        .body(Map.of("code", error.code(), "message", error.getMessage()));
  }
}
