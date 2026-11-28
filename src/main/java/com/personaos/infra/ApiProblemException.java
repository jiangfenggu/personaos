package com.personaos.infra;

/** 携带稳定 HTTP 状态与错误码的业务拒绝；不能用异常文本判断业务分支。 */
public class ApiProblemException extends RuntimeException {
  private final int status;
  private final String code;

  public ApiProblemException(int status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }

  public int status() {
    return status;
  }

  public String code() {
    return code;
  }

  public static ApiProblemException conflict(String message) {
    return new ApiProblemException(409, "CONFLICT", message);
  }

  public static ApiProblemException missing(String message) {
    return new ApiProblemException(404, "NOT_FOUND", message);
  }

  public static ApiProblemException invalid(String message) {
    return new ApiProblemException(400, "INVALID_INPUT", message);
  }
}
