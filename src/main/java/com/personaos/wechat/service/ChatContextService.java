package com.personaos.wechat.service;

import com.personaos.model.pojo.wechat.ChatMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.List;

/**
 * 聊天上下文格式化服务。
 *
 * <p>它把数据库中的最近消息转换成适合放入 Prompt 的纯文本对话历史。</p>
 *
 * @author PersonaOS contributors
 */
@Service
@RequiredArgsConstructor
public class ChatContextService {

    private final ChatMessageService chatMessageService;

    /**
     * 将历史记录转换为 AI 能够理解的对话流。
     *
     * @param conversationId 会话 ID
     * @param limit 最大读取条数
     * @return 可直接拼入 Prompt 的历史对话文本
     */
    public String getRecentHistory(String conversationId, int limit) {
        List<ChatMessage> history = chatMessageService.findRecentMessages(conversationId, limit);

        if (history == null || history.isEmpty()) {
            return "（这是新会话的开始）";
        }

        StringBuilder sb = new StringBuilder();
        for (ChatMessage msg : history) {
            String roleName = msg.isFromUser() ? "用户" : "江先生";
            sb.append(roleName).append(": ").append(msg.getContent()).append("\n");
        }

        return sb.toString();
    }
}
