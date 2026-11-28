package com.personaos.memory.longterm.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 记忆证据映射。
 *
 * <p>该实体对应记忆设计文档中的 M0 原始证据层和“高层记忆必须可追溯”的要求。
 * 长期记忆一旦进入 prompt，就需要能解释“这条偏好来自哪条消息”。因此每条
 * {@link MemoryItem} 都应该尽量挂接原始聊天消息、任务事件或工具结果。</p>
 *
 * <p>一期先记录聊天消息证据，不强制添加数据库外键，是为了避免历史消息清理、
 * 数据导入和跨存储迁移时互相阻塞。后续如果证据链稳定，可以再在迁移脚本中补充
 * 外键或软引用校验。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("memory_evidence")
public class MemoryEvidence {

    /** 证据映射主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 关联的长期记忆主键。 */
    @TableField("memory_id")
    private Long memoryId;

    /** 证据类型，例如 CHAT_MESSAGE、TASK_EVENT、TASK_RUN。 */
    @TableField("evidence_type")
    private String evidenceType;

    /** 证据 ID，例如 chat_message.id。 */
    @TableField("evidence_id")
    private String evidenceId;

    /** 证据摘录，便于后续控制台直接预览来源。 */
    @TableField("evidence_excerpt")
    private String evidenceExcerpt;

    /** 证据映射创建时间。 */
    @TableField("created_at")
    private LocalDateTime createdAt;
}
