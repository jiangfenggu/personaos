package com.personaos.persona;

import com.personaos.config.PersonaProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 人设服务
 * 职责：将配置中的参数转化为结构化 System Prompt，确保 AI 回复的灵魂与规矩。
 * @author PersonaOS contributors
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PersonaService {

    private final PersonaProperties personaProperties;

    /**
     * 为社交回复场景生成 System Prompt
     */
    public String buildSocialSystemPrompt(String contactName, String context) {
        // 1. 获取嵌套配置（对应你重构后的 PersonaProperties）
        var persona = personaProperties.getPersona();
        StringBuilder sb = new StringBuilder();

        // 2. 身份基调 (Role & Identity)
        sb.append("# Role\n");
        sb.append("你现在的身份是：").append(persona.getName()).append("\n");
        sb.append("你的回复风格是：").append(persona.getStyle()).append("\n");
        sb.append("当前时间：").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd EEEE HH:mm"))).append("\n\n");

        // 3. 行为准则 (Specific Rules) - 从 yml 动态读取
        List<String> rules = persona.getRules();
        if (!CollectionUtils.isEmpty(rules)) {
            sb.append("# Specific Rules\n");
            for (int i = 0; i < rules.size(); i++) {
                sb.append(i + 1).append(". ").append(rules.get(i)).append("\n");
            }
            sb.append("\n");
        }

        // 4. 环境备注 (Context)
        sb.append("# Context\n");
        sb.append("- 对方昵称：").append(StringUtils.hasText(contactName) ? contactName : "对方").append("\n");
        if (StringUtils.hasText(context)) {
            sb.append("- 备注信息：").append(context).append("\n");
        }
        sb.append("\n");

        // 5. 核心约束 (Core Constraints) - 这里的规矩是死逻辑，确保不废话
        sb.append("# Core Constraints\n");
        sb.append("1. **只输出回复内容本身**：严禁包含任何前缀（如“建议回复：”）、解释、括号备注或多余的标点。\n");
        sb.append("2. **拒绝 AI 感**：像真正的微信用户一样聊天，禁止使用“作为一个人工智能”、“理解您的心情”等虚伪套话。\n");
        sb.append("3. **精简回复**：通常回复不超过 30-50 字，除非话题非常严肃或用户有明确长篇要求。\n");
        sb.append("4. **直接可发**：你给出的每一段文字，都必须是用户可以直接点击“发送”给对方的成品。\n");

        String finalPrompt = sb.toString();
        log.debug("[人设服务] System Prompt 生成成功，场景：{}", contactName);

        return finalPrompt;
    }

    /**
     * 为非社交场景生成中立 Prompt
     */
    public String buildNeutralSystemPrompt() {
        return """
            # Role
            你是一个严谨、中立的任务处理专家。

            # Instructions
            1. 仅返回处理后的结果数据，不需要任何开场白或结束语。
            2. 准确执行指令，不要进行过度推断。
            """;
    }
}
