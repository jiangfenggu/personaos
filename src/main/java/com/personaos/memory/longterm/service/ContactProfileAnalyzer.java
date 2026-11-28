package com.personaos.memory.longterm.service;

import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 联系人轻量画像分析器。
 *
 * <p>当前阶段只做低风险的结构化归纳：对方是谁、可能感兴趣什么、喜欢/不喜欢什么、
 * 沟通风格和回复建议。人格结论只作为提示，不做心理诊断。</p>
 */
@Component
@RequiredArgsConstructor
public class ContactProfileAnalyzer {

    /**
     * 内部方法 compile。
     */

    private static final Pattern INTEREST_PATTERN = Pattern.compile(
            "(?:喜欢|爱|感兴趣|关注|在看|在玩|最近研究|最近在学)([^。！？；,，\\s]{1,24})");

    private final ProfessionalPersonalityClient professionalPersonalityClient;
    /**
     * 基于主体与新事实分析联系人画像增量。
     *
     * @param subject 记忆主体
     * @param message 触发消息
     * @param facts 新提取事实
     * @return 画像分析结果
     */

    public Map<String, Object> analyze(MemorySubject subject, IncomingMessage message, List<String> facts) {
        Map<String,Object> analysis = analyzeLocal(subject, message, facts);
        Map<String, Object> external = professionalPersonalityClient.analyze(
                subject == null ? "" : subject.subjectId(), message == null ? "" : message.getFromName(),
                facts == null ? List.of() : facts, message == null ? "" : message.getContent());
        if (!external.isEmpty()) analysis.put("externalPersonality", external);
        return analysis;
    }

    /** Deterministic projection only: safe inside the short memory write transaction. */
    public Map<String,Object> analyzeLocal(MemorySubject subject, IncomingMessage message, List<String> facts) {
        List<String> safeFacts = facts == null ? List.of() : facts.stream()
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        String text = String.join("。", safeFacts) + "。" + safe(message == null ? null : message.getContent());

        Map<String, Object> analysis = new LinkedHashMap<>();
        analysis.put("who", inferWho(subject, message, text));
        analysis.put("interests", inferInterests(text));
        analysis.put("likes", inferLikes(safeFacts));
        analysis.put("dislikes", inferDislikes(safeFacts));
        analysis.put("communicationStyle", inferCommunicationStyle(text));
        analysis.put("personalityHint", inferPersonalityHint(text));
        analysis.put("replyAdvice", inferReplyAdvice(text));

        return analysis;
    }
    /**
     * 执行内部方法 inferWho。
     *
     * @param subject 参数
     * @param message 参数
     * @param text 参数
     * @return 返回值
     */

    private Map<String, Object> inferWho(MemorySubject subject, IncomingMessage message, String text) {
        Map<String, Object> who = new LinkedHashMap<>();
        who.put("displayName", safe(message == null ? null : message.getFromName()));
        who.put("subjectType", subject == null ? "" : subject.subjectType());
        who.put("subjectId", subject == null ? "" : subject.subjectId());
        who.put("relationship", inferRelationship(text));
        return who;
    }
    /**
     * 执行内部方法 inferRelationship。
     *
     * @param text 参数
     * @return 返回值
     */

    private String inferRelationship(String text) {
        if (containsAny(text, "客户", "甲方", "买家", "用户")) {
            return "客户/外部合作方";
        }
        if (containsAny(text, "老板", "领导", "上级", "主管")) {
            return "上级/管理者";
        }
        if (containsAny(text, "同事", "搭档", "组员", "团队")) {
            return "同事/协作者";
        }
        if (containsAny(text, "朋友", "兄弟", "姐妹", "同学")) {
            return "朋友/熟人";
        }
        if (containsAny(text, "家人", "爸", "妈", "老婆", "老公")) {
            return "家人";
        }
        return "未明确";
    }
    /**
     * 执行内部方法 inferInterests。
     *
     * @param text 参数
     * @return 返回值
     */

    private List<String> inferInterests(String text) {
        Set<String> interests = new LinkedHashSet<>();
        Matcher matcher = INTEREST_PATTERN.matcher(text);
        while (matcher.find()) {
            String interest = clean(matcher.group(1));
            if (StringUtils.hasText(interest)) {
                interests.add(interest);
            }
        }
        addKeywordInterest(interests, text, "AI", "AI", "大模型", "ChatGPT", "Claude", "DeepSeek");
        addKeywordInterest(interests, text, "编程", "代码", "Java", "Python", "前端", "后端", "数据库");
        addKeywordInterest(interests, text, "创业/商业", "创业", "商业", "产品", "增长", "销售");
        addKeywordInterest(interests, text, "游戏", "游戏", "手游", "Steam");
        addKeywordInterest(interests, text, "健身", "健身", "跑步", "训练", "减脂");
        return new ArrayList<>(interests).stream().limit(8).toList();
    }
    /**
     * 执行内部方法 inferLikes。
     *
     * @param facts 参数
     * @return 返回值
     */

    private List<String> inferLikes(List<String> facts) {
        return facts.stream()
                .filter(fact -> containsAny(fact, "喜欢", "请用", "以后", "尽量", "直接", "简短", "幽默"))
                .map(this::clean)
                .limit(6)
                .toList();
    }
    /**
     * 执行内部方法 inferDislikes。
     *
     * @param facts 参数
     * @return 返回值
     */

    private List<String> inferDislikes(List<String> facts) {
        return facts.stream()
                .filter(fact -> containsAny(fact, "不要", "别", "不喜欢", "少", "避免"))
                .map(this::clean)
                .limit(6)
                .toList();
    }
    /**
     * 执行内部方法 inferCommunicationStyle。
     *
     * @param text 参数
     * @return 返回值
     */

    private Map<String, Object> inferCommunicationStyle(String text) {
        Set<String> traits = new LinkedHashSet<>();
        if (containsAny(text, "简短", "短一点", "别废话", "少寒暄")) {
            traits.add("偏好短回复");
        }
        if (containsAny(text, "直接", "结论", "重点")) {
            traits.add("偏好先说结论");
        }
        if (containsAny(text, "正式", "严肃", "客气", "礼貌")) {
            traits.add("偏好正式礼貌");
        }
        if (containsAny(text, "幽默", "轻松", "表情")) {
            traits.add("接受轻松语气");
        }
        if (traits.isEmpty()) {
            traits.add("沟通风格待观察");
        }
        return Map.of(
                "traits", new ArrayList<>(traits),
                "summary", String.join("，", traits)
        );
    }
    /**
     * 执行内部方法 inferPersonalityHint。
     *
     * @param text 参数
     * @return 返回值
     */

    private Map<String, Object> inferPersonalityHint(String text) {
        String summary = "待观察";
        double confidence = 0.3;
        if (containsAny(text, "直接", "结论", "别废话", "效率")) {
            summary = "可能偏目标导向，重视效率";
            confidence = 0.55;
        } else if (containsAny(text, "担心", "怕", "不确定", "谨慎")) {
            summary = "可能偏谨慎，需要明确确认";
            confidence = 0.5;
        } else if (containsAny(text, "哈哈", "幽默", "轻松", "表情")) {
            summary = "可能接受轻松自然的互动";
            confidence = 0.45;
        }
        return Map.of(
                "summary", summary,
                "confidence", confidence,
                "source", "heuristic"
        );
    }
    /**
     * 执行内部方法 inferReplyAdvice。
     *
     * @param text 参数
     * @return 返回值
     */

    private List<String> inferReplyAdvice(String text) {
        Set<String> advice = new LinkedHashSet<>();
        if (containsAny(text, "简短", "短一点", "别废话", "少寒暄")) {
            advice.add("回复控制在一到两句");
        }
        if (containsAny(text, "直接", "结论", "重点")) {
            advice.add("先给结论，再补必要原因");
        }
        if (containsAny(text, "客户", "甲方", "老板", "领导")) {
            advice.add("保持礼貌，避免替主人做承诺");
        }
        if (containsAny(text, "不要", "别", "涉及付款", "转账", "报价")) {
            advice.add("涉及风险、钱或承诺时等待主人确认");
        }
        if (advice.isEmpty()) {
            advice.add("保持自然、简洁，像本人日常聊天");
        }
        return new ArrayList<>(advice);
    }
    /**
     * 执行内部方法 addKeywordInterest。
     *
     * @param interests 参数
     * @param text 参数
     * @param label 参数
     * @param keywords 参数
     */

    private void addKeywordInterest(Set<String> interests, String text, String label, String... keywords) {
        if (containsAny(text, keywords)) {
            interests.add(label);
        }
    }
    /**
     * 执行内部方法 containsAny。
     *
     * @param text 参数
     * @param keywords 参数
     * @return 返回值
     */

    private boolean containsAny(String text, String... keywords) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }
    /**
     * 执行内部方法 clean。
     *
     * @param value 参数
     * @return 返回值
     */

    private String clean(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.replaceAll("[。！？；,，]+$", "").trim();
    }
    /**
     * 执行内部方法 safe。
     *
     * @param value 参数
     * @return 返回值
     */

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
