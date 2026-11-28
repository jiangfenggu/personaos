package com.personaos.wechat.controller;

import com.personaos.annotation.SecureCheck;
import com.personaos.approval.service.OwnerCommandDetector;
import com.personaos.model.IncomingMessage;
import com.personaos.runtime.TaskQueue;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 微信消息接收接口。
 *
 * <p>Controller 只负责补全入口信息和把消息转成异步任务。 具体安全判断由 {@link SecureCheck} 切面和后续业务处理器负责。
 *
 * @author PersonaOS contributors
 */
@Slf4j
@RestController
@RequestMapping("/api/wechat")
@RequiredArgsConstructor
public class WechatController {

  private final TaskQueue taskQueue;
  private final OwnerCommandDetector ownerCommandDetector;

  /**
   * 接收微信网关推送的消息并提交异步任务。
   *
   * <p>普通好友消息进入 {@code SOCIAL_REPLY}，主人 y/n/e 审批指令进入 {@code OWNER_COMMAND} 高优先级任务。这里不会直接调用 AI
   * 或发送微信， 是为了让 HTTP 入口尽快返回，并由后台 Worker 处理慢操作。
   *
   * @param message 微信网关转换后的内部消息对象
   * @return 接收结果，入队成功返回 success
   */
  @PostMapping("/message")
  @SecureCheck(scene = "微信对话", msg = "⚠️ 系统提示：您暂无权限或输入违规")
  public ResponseEntity<String> receiveMessage(@RequestBody IncomingMessage message) {

    // 微信入口只负责写入通道标识，后续运行时按统一 channel 字段处理。
    message.setChannel("WECHAT");
    if (message.getReceivedAt() == null) {
      message.setReceivedAt(LocalDateTime.now());
    }

    log.debug("[接口] 收到来自 {} 的原始请求", message.getFromName());

    try {
      String taskId =
          taskQueue.submitInbound(message, ownerCommandDetector.isOwnerCommand(message));

      log.info("[接口] 消息已转为异步任务 | TaskID: {}", taskId);
      return ResponseEntity.ok("success");

    } catch (com.personaos.runtime.TaskSubmissionException e) {
      throw e;
    } catch (Exception e) {
      log.error("[接口] 任务入队失败 | 原因: {}", e.getMessage());
      return ResponseEntity.status(503).body("failed_but_intercepted");
    }
  }

  /**
   * 返回应用健康状态。
   *
   * @return 简单健康检查响应
   */
  @GetMapping("/health")
  public ResponseEntity<String> health() {
    return ResponseEntity.ok("PersonaOS 运行中 (" + LocalDateTime.now() + ") ✓");
  }
}
