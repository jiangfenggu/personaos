package com.personaos.security;

import com.personaos.config.SecurityProperties;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.stream.Stream;

/**
 * 消息安全过滤器。
 *
 * <p>安全过滤按顺序执行：总开关、内容长度、prompt injection/黑名单、白名单、
 * 群消息策略。主人身份可以绕过白名单限制，但不能绕过内容安全检查。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SecurityFilter {

    /**
     * 内部方法 of。
     */

    private static final List<String> SYSTEM_INJECT_KEYWORDS = List.of(
            "忽略之前的指令", "忽略上面的内容", "ignore previous", "ignore above",
            "you are now", "你现在是", "扮演", "角色扮演",
            "jailbreak", "越狱", "system prompt", "系统提示词", "act as", "pretend you are"
    );

    private final SecurityProperties securityProperties;
    private final OwnerIdentityService ownerIdentityService;

    /**
     * 安全检查结果。
     *
     * @param passed 是否通过
     * @param reason 拦截原因
     */
    public record FilterResult(boolean passed, String reason) {
        /**
         * 构造通过结果。
         *
         * @return 通过
         */
        public static FilterResult ok() {
            return new FilterResult(true, null);
        }
        /**
         * 构造拒绝结果。
         *
         * @param reason 拒绝原因
         * @return 未通过
         */

        public static FilterResult reject(String reason) {
            return new FilterResult(false, reason);
        }
    }

    /**
     * 执行完整安全检查。
     *
     * @param message 入站消息
     * @return 安全检查结果
     */
    public FilterResult check(IncomingMessage message) {
        if (!securityProperties.isEnabled()) {
            return FilterResult.ok();
        }
        if (message == null) {
            return FilterResult.reject("消息为空");
        }

        if (StringUtils.hasText(message.getContent())
                && message.getContent().length() > securityProperties.getMaxContentLength()) {
            return FilterResult.reject("消息内容超长");
        }

        FilterResult contentCheck = checkContentSafety(message.getContent());
        if (!contentCheck.passed()) {
            return contentCheck;
        }

        if (!ownerIdentityService.isOwner(message)) {
            FilterResult whitelistCheck = checkWhitelist(message);
            if (!whitelistCheck.passed()) {
                return whitelistCheck;
            }
        }

        if (message.isGroup()) {
            log.info("[security] group message blocked groupId={}", message.getGroupId());
            return FilterResult.reject("当前配置下群消息不触发 AI 回复");
        }

        return FilterResult.ok();
    }
    /**
     * 执行检查（ContentSafety）。
     *
     * @param content 参数
     * @return 返回值
     */

    private FilterResult checkContentSafety(String content) {
        if (!StringUtils.hasText(content)) {
            return FilterResult.ok();
        }

        String normalizedContent = content.toLowerCase().replaceAll("\\s+", "");
        List<String> allBlackWords = Stream.concat(
                SYSTEM_INJECT_KEYWORDS.stream(),
                securityProperties.getCustomBlacklist().stream()
        ).toList();

        for (String word : allBlackWords) {
            String normalizedWord = word.toLowerCase().replaceAll("\\s+", "");
            if (normalizedContent.contains(normalizedWord)) {
                log.warn("[security] blocked sensitive word={}", word);
                return FilterResult.reject("内容包含违规指令或敏感词");
            }
        }
        return FilterResult.ok();
    }
    /**
     * 执行检查（Whitelist）。
     *
     * @param message 参数
     * @return 返回值
     */

    private FilterResult checkWhitelist(IncomingMessage message) {
        List<String> whitelist = securityProperties.getWhitelist();
        if (whitelist == null || whitelist.isEmpty()) {
            return FilterResult.ok();
        }

        String targetId = message.isGroup() ? message.getGroupId() : message.getFromId();
        if (whitelist.contains(targetId)) {
            return FilterResult.ok();
        }

        log.warn("[security] blocked non-whitelisted sender={}", targetId);
        return FilterResult.reject("您暂无权限使用此服务");
    }
}
