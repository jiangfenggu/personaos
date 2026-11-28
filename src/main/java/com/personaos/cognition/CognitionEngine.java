package com.personaos.cognition;

import com.personaos.cognition.rules.DangerousOperationRule;
import com.personaos.cognition.rules.FinancialKeywordRule;
import com.personaos.cognition.rules.GroupMessageRule;
import com.personaos.cognition.rules.OwnerDirectApproveRule;
import com.personaos.memory.ProceduralMemoryService;
import com.personaos.model.IncomingMessage;
import com.personaos.runtime.TaskTypes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jeasy.rules.api.Facts;
import org.jeasy.rules.api.Rules;
import org.jeasy.rules.api.RulesEngine;
import org.jeasy.rules.api.RulesEngineParameters;
import org.jeasy.rules.core.DefaultRulesEngine;
import org.springframework.stereotype.Service;

/**
 * 认知内核 — 重新设计版本（使用 Easy Rules）
 *
 * <p>为什么从 JSON字符串解析 改为 Easy Rules：
 *
 * <p>旧方案的问题： 1. 条件存JSON字符串，解析慢且容易出bug（类型不安全） 2. 只支持简单的字段比较，不能写复杂条件（如 "A且B" 或 "A或B"） 3.
 * 规则文件分散在数据库，调试困难 4. 没有短路机制，一条规则命中后还会继续跑其他规则
 *
 * <p>Easy Rules 的优势： 1. 注解驱动，类型安全，编译期检查 2. 支持任意复杂的Java条件表达式 3. 内置优先级 + 短路（第一条命中即停止） 4.
 * 规则类独立文件，易于测试和维护 5. 轻量级，Spring Boot 原生友好
 *
 * <p>三阶段决策流程： 阶段1：硬编码规则（Easy Rules，零LLM） 主人直通 > 金融挂起 > 群消息拒绝 > 危险操作挂起
 * 阶段2：价值评分（可配置开关，默认关闭；启用后异步带超时调用 AI，失败保守放行） 阶段3：经验检索（只对复杂任务查程序记忆）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CognitionEngine {

  private final ProceduralMemoryService proceduralMemory;
  private final ValueScoringService valueScoringService;

  /**
   * 认知决策结果。
   *
   * @param action 决策动作，取值为 APPROVE、REJECT 或 SUSPEND
   * @param reason 决策原因
   * @param suggestedPath 建议的 AI 或执行路径，可为空
   */
  public record Decision(String action, String reason, String suggestedPath) {
    /**
     * 裁决是否为批准。
     *
     * @return 批准返回 {@code true}
     */
    public boolean isApproved() {
      return "APPROVE".equals(action);
    }

    /**
     * 裁决是否为拒绝。
     *
     * @return 拒绝返回 {@code true}
     */
    public boolean isRejected() {
      return "REJECT".equals(action);
    }

    /**
     * 裁决是否为挂起（需进一步处理）。
     *
     * @return 挂起返回 {@code true}
     */
    public boolean isSuspended() {
      return "SUSPEND".equals(action);
    }
  }

  // ── 规则引擎初始化 ─────────────────────────────────────────────
  // skipOnFirstAppliedRule = true：第一条规则命中后立即停止，不继续匹配
  // 这保证了规则执行的可预测性和短路行为
  /** 内部方法 DefaultRulesEngine。 */
  private final RulesEngine rulesEngine =
      new DefaultRulesEngine(new RulesEngineParameters().skipOnFirstAppliedRule(true));

  // 规则集（按优先级顺序：1=主人直通, 2=金融挂起, 3=群消息, 4=危险操作）
  /** 内部方法 Rules。 */
  private final Rules rules =
      new Rules(
          new OwnerDirectApproveRule(),
          new FinancialKeywordRule(),
          new GroupMessageRule(),
          new DangerousOperationRule());

  /**
   * 对一条消息做完整的三阶段决策。
   *
   * <p>阶段1使用 Easy Rules 做硬规则短路；阶段2按配置执行价值评分； 阶段3查询程序记忆并返回建议路径。价值评分启用时会经统一路由调用 LLM；认知层
   * 只负责决定消息是否允许进入后续草稿生成。
   *
   * @param message 内部消息对象
   * @param ownerWxId 主人微信 ID
   * @return 认知决策结果
   */
  public Decision decide(IncomingMessage message, String ownerWxId) {

    // 构建决策上下文（规则引擎的"事实"对象）
    DecisionContext ctx =
        DecisionContext.builder()
            .fromId(message.getFromId())
            .fromName(message.getFromName())
            .contentLower(message.getContent().toLowerCase())
            .trustLevel(message.getFromId().equals(ownerWxId) ? "OWNER" : "FRIEND")
            .group(message.isGroup())
            .taskType(TaskTypes.SOCIAL_REPLY)
            .build();

    // ── 阶段1：Easy Rules 硬规则匹配（零LLM，毫秒级）──────────
    Facts facts = new Facts();
    facts.put("ctx", ctx);
    rulesEngine.fire(rules, facts);

    if (ctx.hasDecision()) {
      log.info("[认知] 阶段1命中 | 动作:{} 原因:{}", ctx.getDecision(), ctx.getReason());
      return new Decision(ctx.getDecision(), ctx.getReason(), null);
    }

    // ── 阶段2：价值评分（可配置开关，默认关闭；启用后异步带超时调用 AI，失败放行）──
    ValueScoringService.ValueScore valueScore = valueScoringService.score(ctx);
    if (!valueScore.passed()) {
      log.info("[认知] 阶段2价值评分拒绝 | score={} reason={}", valueScore.score(), valueScore.reason());
      return new Decision("REJECT", "价值评分未通过：" + valueScore.reason(), null);
    }
    log.debug("[认知] 阶段2价值评分通过 score={}", valueScore.score());

    // ── 阶段3：经验检索（只对复杂任务，聊天不查）────────────
    // SOCIAL_REPLY 会被 ProceduralMemoryService 内部过滤，直接返回null
    String suggestedPath = proceduralMemory.findBestPath(ctx.getTaskType());

    log.debug("[认知] 三阶段通过 | suggestedPath:{}", suggestedPath);
    return new Decision("APPROVE", "三阶段均通过", suggestedPath);
  }
}
