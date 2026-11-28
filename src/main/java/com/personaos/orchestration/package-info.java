/**
 * 声明式工作流与有界 Agent 规划，复用 task_plan/task_plan_step 而非建立第二个状态源。
 *
 * <p>PlanExecutor 为运行时适配层；v1 历史计划走 PlanStore，v2 计划走 DagPlanEngine/PlanV2Store。 模型输出必须经过
 * DagValidator。每个 Runner 只执行一个已授权能力，状态、重试、预算由 Store 控制。
 *
 * <p>计划审核允许开始执行；审批门允许通过某检查点；工具审批允许执行具体参数的一次外部动作。 三者不是同一种权限。断点调试请从 DagPlanEngine.run 和
 * PlanV2Store.begin/finish 开始。 学习材料：docs/learning/07-planning.md。
 */
package com.personaos.orchestration;
