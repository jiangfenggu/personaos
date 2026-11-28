# 6. 上下文、事实记忆、RAG 与知识图谱

## 学习目标与前置知识

了解 JSON、SQL 过滤和向量相似度的基本含义。学会先问“能不能读”，再问“哪条最相关”。

```mermaid
flowchart LR
    Message[已认证消息] --> Subject[主人与主体解析]
    Subject --> History[隔离会话历史]
    Subject --> Facts[长期显式事实]
    Subject --> Rag[按可见范围过滤的 RAG]
    History --> Context[上下文预算与压缩]
    Facts --> Context
    Rag --> Context
    Facts --> Evidence[确认事实与来源]
    Evidence --> Graph[知识关系投影]
```

## 四种数据的区别

会话历史记录“当时说了什么”；事实记忆记录经过提取和敏感过滤的稳定信息；RAG 检索文档片段；图谱连接有证据的主体、事实和关系。
图谱不是新的权威事实库。确定性边可以从已确认事实重建；模型推断的边先进入 PENDING，批准也不自动授予工具权限。

## 源码与断点

- [ConversationKey](../../src/main/java/com/personaos/channel/ConversationKey.java)：owner、channel、GROUP/CONTACT、外部 ID 共同形成会话坐标。
- [MemorySubjectResolver](../../src/main/java/com/personaos/memory/longterm/service/MemorySubjectResolver.java)：跨平台身份映射优先于通道 ID 回退。
- [MemoryFactStore](../../src/main/java/com/personaos/memory/longterm/service/MemoryFactStore.java)：来源去重与短事务。
- [RagDocumentMapper](../../src/main/java/com/personaos/rag/RagDocumentMapper.java)：`searchVisible` 先过滤域，再按向量距离排序。
- [KnowledgeGraphService](../../src/main/java/com/personaos/memory/graph/KnowledgeGraphService.java)：节点、关系、来源与审核。

在 `ConversationKey.of`、`MemorySubjectResolver.resolve` 和 `searchVisible` 参数处观察同一个联系人跨平台后的身份。
主体相同不代表所有会话可以混用：群组与私聊仍需明确范围。

## RAG 可见范围

| 范围 | 管理员查询 | 社交回复召回 |
| --- | --- | --- |
| OWNER_PRIVATE | 可以 | 不可以 |
| SUBJECT_PRIVATE | 可以 | 仅当前主体匹配时 |
| OWNER_SHARED | 可以 | 同主人域的联系人/群可用 |

旧知识没有 owner 时保持管理私有。不能因为升级新增字段就默认把私密文档分享给所有联系人。
默认 embedding placeholder 只验证管线，不证明语义检索有效；真实语义实验需配置实际 embedding 服务，并匹配数据库维度。

## 实验、失败和验收

```powershell
mvn test '-Dtest=ConversationKeyTest,MemoryFactStoreTest,MemoryPostgresIntegrationTest'
mvn test '-Dtest=RagVisibilityPostgresIntegrationTest'
```

第二条使用独立 pgvector 容器，并执行两份可选 SQL。默认应用迁移不要求向量扩展。
实验中写入 Alice 私有、Bob 私有、主人私有和共享文档：Alice 的社交查询只应得到 Alice 私有与共享。
改变 owner 或把联系人改成群组后，不应得到原域的私有内容。

图谱实验先确认事实，再点“重建关系”，检查 `memoryId` 来源。删除/停用事实后重新投影，旧确定性关系应变为 INACTIVE。
