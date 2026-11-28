package com.personaos.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.personaos.approval.service.DraftService;
import com.personaos.channel.MessageDeliveryService;
import com.personaos.owner.OwnerIdentityService;
import com.personaos.runtime.TaskQueue;
import com.personaos.runtime.TaskTypes;
import com.personaos.security.RiskLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 处理主人审批命令的 Agent Worker。
 *
 * <p>主人发送的 {@code y/n/e} 命令会作为高优先级 {@code OWNER_COMMAND} 任务进入运行时。
 * 本 Worker 只负责解析任务 payload、调用 {@link DraftService} 完成审批动作，并把处理结果
 * 回发给主人；草稿状态和任务状态仍由 {@code DraftService} 统一维护。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OwnerCommandAgentWorker implements AgentWorker {

    /**
     * 内部方法 AgentDescriptor。
     */

    private static final AgentDescriptor DESCRIPTOR = new AgentDescriptor(
            "owner-command",
            "approval",
            Set.of(TaskTypes.OWNER_COMMAND),
            1,
            RiskLevel.L3_EXTERNAL_WRITE,
            false,
            Set.of("owner-channel")
    );

    private final DraftService draftService;
    private final MessageDeliveryService messageDeliveryService;
    private final OwnerIdentityService ownerIdentityService;
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * 返回本 Agent 的调度元信息。
     *
     * @return Agent 描述符
     */
    @Override
    public AgentDescriptor descriptor() {
        return DESCRIPTOR;
    }

    /**
     * 执行主人命令任务。
     *
     * @param context 当前任务运行上下文
     * @return Agent 执行结果
     * @throws Exception 当身份复核、payload 解析或消息发送失败时抛出
     */
    @Override
    public AgentRunResult run(TaskRunContext context) throws Exception {
        TaskQueue.SocialPayload payload = mapper.readValue(context.payload(), TaskQueue.SocialPayload.class);
        // 发送者与渠道必须传入服务层复核，不能仅凭任务类型认定其拥有审批权。
        String result = draftService.handleOwnerCommand(payload.channel(), payload.fromId(), payload.content());
        String channel = payload.channel();
        messageDeliveryService.send(channel, ownerIdentityService.ownerIdFor(channel), result,
                "owner-command-" + context.taskId());
        log.info("[Agent:{}] owner command completed task={} result={}",
                agentName(), context.taskId(), result);
        return AgentRunResult.done(result);
    }
}
