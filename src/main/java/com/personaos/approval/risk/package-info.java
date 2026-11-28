/**
 * 风险复核将“允许继续准备回复”和“允许发送回复”分开。
 *
 * <p>TaskResultCommitter 在当前租约下同时提交复核记录与任务挂起。审核服务在任务行锁内核对
 * taskType、currentStep、载荷摘要、规则版本和审核版本。许可只能对应这条任务的原始意图， 恢复时安全过滤仍执行，草稿仍需要单独批准。
 * 学习材料：docs/learning/02-message-and-review.md。
 */
package com.personaos.approval.risk;
