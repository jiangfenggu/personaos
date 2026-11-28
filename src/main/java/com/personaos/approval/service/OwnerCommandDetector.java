package com.personaos.approval.service;

import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 主人审批指令识别器。
 *
 * <p>审批指令属于 PersonaOS 的通用审批语义，不属于微信协议。该类从微信包迁出后，
 * 微信、Telegram、飞书入口都可以依赖同一个指令识别器，避免每个通道各自实现
 * {@code y/n/e 草稿ID} 的解析前置判断；{@code r/s 草稿ID} 用于主人核对未知发送结果。</p>
 */
@Component
@RequiredArgsConstructor
public class OwnerCommandDetector {

    private final OwnerIdentityService ownerIdentityService;

    /**
     * 判断消息是否是主人审批指令。
     *
     * @param message 待识别的内部消息对象
     * @return 是主人审批指令则返回 {@code true}
     */
    public boolean isOwnerCommand(IncomingMessage message) {
        if (message == null || !StringUtils.hasText(message.getFromId())
                || !StringUtils.hasText(message.getContent())) {
            return false;
        }
        if (!ownerIdentityService.isOwner(message)) {
            return false;
        }

        String content = message.getContent().trim().toLowerCase(Locale.ROOT);
        return content.matches("^[yners]\\s+\\S+.*");
    }
}
