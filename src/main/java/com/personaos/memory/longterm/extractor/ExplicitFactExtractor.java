package com.personaos.memory.longterm.extractor;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 显式事实提取器。
 *
 * <p>该提取器只处理用户消息中非常明确的长期偏好、身份描述和行为约束，例如
 * “以后...”“不要...”“我喜欢...”。它有意不使用 LLM，原因有三点：</p>
 *
 * <p>第一，一期目标是打通可审计的最小链路，规则提取的行为更稳定；第二，当前项目
 * 还没有记忆审核控制台，过早引入 LLM 提炼容易把噪声写入长期记忆；第三，这些规则
 * 命中的事实都能直接挂接聊天消息证据，便于用户后续审查。</p>
 *
 * <p>后续如果要提高召回率，可以在该类旁边新增 LLM 版本的提取器，并通过策略类选择
 * “规则提取”“LLM 提取”或“两者合并”。不要把 LLM 调用直接塞回
 * {@code LongTermMemoryService}，否则服务会再次变成难以测试的大模块。</p>
 */
@Component
public class ExplicitFactExtractor {

    /**
     * 一期只关心“显式偏好 / 身份 / 约束”这一类可直接转长期记忆的表达。
     * 正则上限控制在几十个字符内，避免把整段聊天误写成长期记忆。
     */
    private static final List<Pattern> FACT_PATTERNS = List.of(
            Pattern.compile("(以后[^。！？!?,，]{2,40})"),
            Pattern.compile("(不要[^。！？!?,，]{1,40})"),
            Pattern.compile("(别[^。！？!?,，]{1,40})"),
            Pattern.compile("(请用[^。！？!?,，]{1,40})"),
            Pattern.compile("(记住[^。！？!?,，]{1,50})"),
            Pattern.compile("(我是[^。！？!?,，]{1,30})"),
            Pattern.compile("(我叫[^。！？!?,，]{1,20})"),
            Pattern.compile("(叫我[^。！？!?,，]{1,20})"),
            Pattern.compile("(我喜欢[^。！？!?,，]{1,30})"),
            Pattern.compile("(我习惯[^。！？!?,，]{1,30})"),
            Pattern.compile("(请直接[^。！？!?,，]{1,30})"),
            Pattern.compile("(尽量[^。！？!?,，]{1,30})")
    );

    /**
     * 从用户原始文本中提取可进入长期记忆的候选事实。
     *
     * <p>返回值会保持命中顺序并去重。这里不尝试解释上下文，也不尝试解决冲突；
     * 冲突、失效和人工审核应该在后续记忆治理模块里处理。</p>
     *
     * @param content 用户原始文本
     * @return 去重后的候选事实列表
     */
    public List<String> extractFacts(String content) {
        String normalized = normalizeText(content);
        if (!StringUtils.hasText(normalized) || normalized.length() < 3) {
            return List.of();
        }

        Set<String> facts = new LinkedHashSet<>();
        for (Pattern pattern : FACT_PATTERNS) {
            Matcher matcher = pattern.matcher(normalized);
            while (matcher.find()) {
                String fact = normalizeFact(matcher.group(1));
                if (StringUtils.hasText(fact) && fact.length() >= 3) {
                    facts.add(fact);
                }
            }
        }
        return new ArrayList<>(facts);
    }

    /**
     * 归一化自由文本，减少因为换行和多余空格造成的重复记忆。
     *
     * @param content 原始文本
     * @return 清理后的文本
     */
    public String normalizeText(String content) {
        if (!StringUtils.hasText(content)) {
            return "";
        }
        return content.replace('\n', ' ')
                .replace('\r', ' ')
                .replace("  ", " ")
                .trim();
    }

    /**
     * 清理正则命中的事实片段。
     *
     * @param fact 正则命中的候选事实
     * @return 去掉结尾标点后的事实文本
     */
    private String normalizeFact(String fact) {
        String normalized = normalizeText(fact);
        while (normalized.endsWith("。") || normalized.endsWith("！") || normalized.endsWith("？")
                || normalized.endsWith("，") || normalized.endsWith(",")) {
            normalized = normalized.substring(0, normalized.length() - 1).trim();
        }
        return normalized;
    }
}
