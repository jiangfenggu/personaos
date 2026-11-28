package com.personaos.memory.longterm.service;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Deterministic guard before text is promoted into long-term memory.
 */
@Component
public class SensitiveMemoryFilter {

    /**
     * 内部方法 of。
     */

    private static final List<Pattern> BLOCK_PATTERNS = List.of(
            Pattern.compile("(?i)(api[_-]?key|secret|token|password|passwd|private key|access key)"),
            Pattern.compile("(?i)(银行卡|身份证|护照|密码|验证码|私钥|助记词|银行卡号|信用卡)"),
            Pattern.compile("\\b\\d{15}(?:\\d{2}[0-9xX])?\\b"),
            Pattern.compile("\\b(?:\\d[ -]*?){13,19}\\b"),
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----")
    );

    /**
     * 内部方法 of。
     */

    private static final List<Pattern> REDACT_PATTERNS = List.of(
            Pattern.compile("(?i)(api[_-]?key|secret|token|password|passwd)\\s*[:=]\\s*\\S+"),
            Pattern.compile("\\b\\d{15}(?:\\d{2}[0-9xX])?\\b"),
            Pattern.compile("\\b(?:\\d[ -]*?){13,19}\\b")
    );
    /**
     * 评估文本敏感级别，决定是否允许写入或需脱敏。
     *
     * @param text 待评估文本
     * @return 过滤决策
     */

    public FilterDecision evaluate(String text) {
        if (!StringUtils.hasText(text)) {
            return FilterDecision.allowed("");
        }
        for (Pattern pattern : BLOCK_PATTERNS) {
            if (pattern.matcher(text).find()) {
                return FilterDecision.rejected("sensitive-memory");
            }
        }
        return FilterDecision.allowed(text);
    }
    /**
     * 对文本中的敏感片段做脱敏替换。
     *
     * @param text 原始文本
     * @return 脱敏后文本
     */

    public String redact(String text) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        String redacted = text;
        for (Pattern pattern : REDACT_PATTERNS) {
            redacted = pattern.matcher(redacted).replaceAll("[REDACTED]");
        }
        return redacted;
    }

    public record FilterDecision(boolean allowed, String reason, String safeText) {
        static FilterDecision allowed(String safeText) {
            return new FilterDecision(true, null, safeText);
        }

        static FilterDecision rejected(String reason) {
            return new FilterDecision(false, reason, "");
        }
    }
}
