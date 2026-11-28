# 5. 状态、租约、事务与幂等

## 学习目标与前置知识

需要理解 SQL 唯一约束、UPDATE 条件和 Spring 事务代理。本章是项目最重要的工程课。

```mermaid
flowchart TD
    Request[任务提交] --> Tx[提交键与 READY 同事务]
    Tx --> Signal[Redis 唤醒]
    Tx --> Scan[数据库调度扫描]
    Signal --> Claim[条件 UPDATE 原子领取]
    Scan --> Claim
    Claim --> Network[事务外模型或网络调用]
    Network --> Business[短事务校验租约与业务键]
    Business --> Finish[提交任务结果与审计]
```

## 三种“重复”不要混为一谈

| 重复发生的位置 | 防护 | 为什么需要 |
| --- | --- | --- |
| HTTP/平台重复投递 | 提交键＋参数摘要 | 同一个意图只创建一个任务 |
| Worker 重跑 | 业务操作键＋唯一约束 | 同一个任务只产生一个有效草稿/脚本 |
| 外部工具或消息发送 | 远端幂等键或 UNKNOWN 核对 | 本地提交不能撤销已发生的远端副作用 |

只给 taskId 加唯一索引解决不了草稿重复；只让 Redis 出队一次解决不了进程崩溃。

## 阅读与断点

- [TaskSubmissionStore](../../src/main/java/com/personaos/runtime/TaskSubmissionStore.java)：`REQUIRES_NEW` 确保接收已持久化后才答复成功。
- [TaskSnapshotStore](../../src/main/java/com/personaos/runtime/TaskSnapshotStore.java)：`tryClaim`、`requireActiveClaim`、`finishClaim`。
- [SocialWriteStore](../../src/main/java/com/personaos/social/SocialWriteStore.java)：旧 Worker 失去租约后不能写新草稿。
- [ContentWriteStore](../../src/main/java/com/personaos/content/ContentWriteStore.java)：脚本与断点同事务。
- [DraftNotificationDelivery](../../src/main/java/com/personaos/approval/service/DraftNotificationDelivery.java)：通知 outbox。

锁顺序固定为任务行、所属业务行。必须取得行锁后再检查租约时间，因为等待锁期间也可能过期。
网络调用不能放在持锁事务里。模型很慢时，长事务会放大锁等待；网络失败也无法真正回滚远端动作。

## 真实数据库实验

```powershell
mvn test '-Dtest=RuntimeRecoveryPostgresIntegrationTest,BusinessRecoveryPostgresIntegrationTest'
```

关注并发领取只能有一个赢家、审计失败整体回滚、失效 token 不能完成、脚本与断点只创建一次。
这些结论必须用 PostgreSQL 验证。Mockito 只能证明“调用了 Mapper”，证明不了 SQL 隔离语义。

## 重启实验

运行 `scripts/verify_local_stack.py`。脚本在计划等待审核时停止并重启 JVM，再审核继续执行。
它故意让 Redis 不可用，验证 PostgreSQL Dispatcher 可以完成任务。
在课堂手工实验中只停止隔离实例，不对真实业务库随意删除队列、修改状态或缩短租约。
