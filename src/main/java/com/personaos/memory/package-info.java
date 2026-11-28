/**
 * 程序经验记录和受控复用。这里的“学习”保存声明式路径与运行统计，不训练模型权重。
 *
 * <p>计划终态与 outbox 共事务；ExecutionLearningJob 对每条 outbox 调用独立事务累计结果。
 * 相同计划不会计数两次，未确认路径不会自动执行。目标相似度先过滤，再按置信度重排。 旧自由文本和脱敏后无法安全参数化的工具路径仅作为观察资料。
 * 学习材料：docs/learning/08-experience.md。
 */
package com.personaos.memory;
