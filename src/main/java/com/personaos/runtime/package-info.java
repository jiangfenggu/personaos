/**
 * 持久化 Agent 运行时：PostgreSQL 保存事实，Redis 只加速唤醒。
 *
 * <p>阅读顺序：TaskQueue → TaskSubmissionStore → TaskDispatcher/TaskWorker → TaskResultCommitter →
 * TaskSnapshotStore。提交键、任务键、业务操作键和远端幂等键解决不同层次的重复问题，不能互相替代。
 *
 * <p>事务只围绕数据库事实。外部网络放在事务外；租约使旧执行者失去提交资格，但不能撤回已发出的请求。 测试入口为 RuntimeRecoveryPostgresIntegrationTest 与
 * BusinessRecoveryPostgresIntegrationTest。 学习材料：docs/learning/05-durable-runtime.md。
 */
package com.personaos.runtime;
