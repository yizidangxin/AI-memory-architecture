# Memory Library · 基于服务器的 AI 记忆容器

一个可嵌入服务器进程的记忆库：**证据可追溯、派生状态可重算、写入必须经过候选校验**。

Java 21 / Maven / 无框架依赖（唯一运行时依赖是 Gson 2.15.0）。库本身不含任何角色、世界观或业务内容——这些全部由接入方提供。

---

## 一、它解决什么问题

在一段长期交互中保存"重要经历"与"关系变化"，同时满足三条硬约束：

1. **外部状态是事实的唯一权威**。库不推断外部世界；它只保存被明确告知或已确认的内容。
2. **生成侧输出是不可信数据**。模型只能提交候选，由程序校验后才写入。
3. **能推导的值不存储**。强度、新近度、置信度全部按需重算，只留证据。

## 二、五块结构

| 块 | 代码 | 拥有 | 不拥有 |
|---|---|---|---|
| 服务端授权（外部） | `core.auth` | 身份、场景、可见字段、转述授权契约 | 记忆读写、检索、生成 |
| 记忆核心 | `core.store` `core.rules` `core.model` | 唯一写存储入口、冲突、归档、删除、版本 | 检索排序、上下文组装、模型调用 |
| 上下文组装 | `core.retrieve` `core.express` | 资格过滤、排序、预算裁剪、注入顺序 | 写存储、改状态、判权限 |
| 生成与候选校验 | `core.candidate` `core.growth` `core.hint` `core.relay` | 候选校验、在线转述校验 | 直接写库、绕过版本校验、拿工具权限 |
| 后台整理器 | `core.rules.BackgroundMaintenanceWorker` `SessionDigest` | 摘要、梦、纠错复核、失效处理 | 在线回复、权限判定 |

块间约束：只有记忆核心写存储；生成块不碰存储；组装块只读；后台只提交候选，不改在线状态。

`MemoryManager` 是编排门面，不实现持久化、检索算法或表达策略。九层 `MemoryLayer` 是记录分类，不是九个模块。

## 三、主流程

```
授权 → 读取证据与认知 → 硬过滤 → 检索排序 → 预算组装
     → 一次生成 → 候选校验写入 → 后台整理
```

只有**检索排序**用综合分；冲突、归档、主动表达各用各的规则。

## 四、核心设计

### 4.1 三个时间，两类派生值

**存储**：事件发生时间、系统记录时间、最近一次独立确认时间、确认事件表。

**不存储**：`strength`、`recency`、`confidence`。

```
strength   = exp(-(now - 最近独立确认时间) / 半衰期(类型))
recency    = f(now - 事件发生时间)            // 只用于排序
confidence = f(最高来源级别, 独立确认次数, 矛盾次数)
```

**独立确认**要求不同原始来源、不同事件、不同观察者三者同时满足。同源转述、重复提取、模型再生成、检索命中都不算。

这样拆的原因：强度只回答"多久没被真正确认"，置信度只回答"证据有多强"。用事件发生时间做衰减起点，今天确认三个月前的事会立刻归档；把确认次数加进强度，又会把"更可信"和"更难忘"混成一件事。

### 4.2 四个判断各归其位

| 判断 | 归属 | 形态 |
|---|---|---|
| 检索排序 | `MemoryRetriever` | 唯一评分器：长记忆 `0.65·相关度 + 0.35·重要度`，L8 另加新鲜度；再乘层权重；相关性先过绝对门槛，不做候选集内归一 |
| 冲突处理 | `ConflictResolver` | 规则：来源资格 → 可信级别 → 有效时间；分不出则双方保留标 `conflictPending`，不用 ID 裁决事实 |
| 归档 | `MemoryManager.archiveFadedDaily` | 日常低权重只由强度门槛决定；重要事件、承诺、摘要、成长只由生命周期决定 |
| 主动表达 | `ExpressionPolicy` + `ExpressionSelector` | 先过布尔资格，再在合格集内按 `max(对话, 场景, 任务)` 排序 |

### 4.3 念头与梦

`ThoughtPool` 维护 L6 念头，`urge` 按 `importance × 0.02/小时` 升温，达阈值且**当前话题相关**才可释放；每轮最多一条，表达后进入冷却。

梦由会话整理生成，强制标记 `fictional` + `FICTION`：可以表达，**不作为事实证据、不作为成长依据**。这条在 `CandidateValidator`、`GrowthEngine.validEvidence`、`ConfirmationService` 三处独立拦截。

### 4.4 行为提示三态

```
DRAFT → ACTIVE → RETIRED
```

候选先入 `DRAFT`，通过白名单（类别、长度、条数、来源版本、越权指令扫描）后自动 `ACTIVE`。成长结论更新时只置 `needsReview`，**不改写**已生效提示；来源失效由 `invalidateCascade` 推向 `RETIRED`，退役后不可重新激活。

### 4.5 删除与纠错

不建依赖索引，按 `evidenceIds` 扫描派生项：

- **删除**：移除原文与派生项，写删除标记，阻止旧任务重建。
- **纠错**：走 `INVALIDATE`，保留记录并标 `INVALIDATED`，级联失效派生内容。
- **替代**：`UPDATE` 把旧记录置 `SUPERSEDED`，并传递标记派生项 `needsReview`。

## 五、构建与运行

### 5.1 环境

- JDK 21
- Maven 3.9+
- 首次构建需联网解析依赖（Gson 2.15.0、JUnit 5）

### 5.2 构建

```bash
mvn clean verify
```

产物：`target/memory-library-3.0.0.jar`（67 个 `core/*` class + `memory.properties`）。

### 5.3 运行示例

示例位于 `integration/`，默认不参与构建（避免被打进库 jar）。加 `-Pexamples` 编译：

```bash
mvn -q -Pexamples compile
java -cp "target/classes:$HOME/.m2/repository/com/google/code/gson/gson/2.15.0/gson-2.15.0.jar" \
     integration.FakeServerAdapter
```

Windows 下把 classpath 分隔符换成 `;`。

输出为一次完整的八触点流程：认证、发言、服务器事件、转述、上下文组装、候选提交、删除、下线。

性能基准同样需要该 profile：

```bash
java -Xmx256m -cp "target/classes:$HOME/.m2/repository/com/google/code/gson/gson/2.15.0/gson-2.15.0.jar" \
     integration.PerformanceBenchmark
```

它在 10,000 条记录上测量检索、组装、删除与冷加载，输出 JSON 到标准输出。参考值（32 核 / JDK 21.0.13 / 256 MiB 堆）：检索 p95 约 3.7 ms，组装 p95 约 5.0 ms，删除 p95 约 1.3 ms，冷加载约 134 ms。单机数字，不代表生产容量。

### 5.4 覆盖率

```bash
mvn clean verify
python3 scripts/coverage_gate.py target/site/jacoco/jacoco.csv
```

门禁：`core.*` 行覆盖 ≥ 70%，`core.rules` 分支覆盖 ≥ 80%。

## 六、接入方案

### 6.1 八个接入点

| # | 时机 | 动作 | 失败处理 |
|---|---|---|---|
| 1 | 登录 | 认证后 `load()` 并 `startSession(identity)` | 未认证拒绝读取；加载损坏不得覆盖数据 |
| 2 | 发言 | `recordTurn(userText, assistantText)`，保留原始证据 | 不把模型推断伪装成玩家原话 |
| 3 | 服务器事件 | `recordServerEvent(...)` 或提交可信事件候选 | 仅映射服务器核实过的事件 |
| 4 | 转述 | `RelayPolicy` 校验后 `recordSocialTransmission(...)` | 拒绝无根证据、越权或超跳数转述 |
| 5 | 生成前 | `contextBlock(query, budgetChars)` | 检索不可用则跳过记忆，用普通兜底 |
| 6 | 模型返回 | 转为 `MemoryCandidate` 并 `submitCandidate(...)` | 依据、版本、类型或权限失败则拒绝并审计 |
| 7 | 删除请求 | 身份绑定后 `requestDelete(...)` / `deleteMemory(...)` | 只删当前分区，扫描派生项，阻止旧任务重建 |
| 8 | 下线 | `endSession()` 并安排后台整理 | 不推进外部时间；旧快照不能覆盖新状态 |

### 6.2 实现四个契约

库不实现认证与权限，接入方必须提供：

```java
IdentityProvider   // 当前已认证身份；返回 null 即拒绝
Clock              // 注入时钟，便于测试与回放
VisibilityPolicy   // canSee(record) + visibleFields(viewer, target)
RelayPolicy        // canRelay(speaker, recipient, record)
```

### 6.3 最小代码

```java
Identity identity = new Identity(uid, npcId, sceneId, serverSessionId); // 必须来自服务器认证
MemoryManager mem = new MemoryManager(dir, identity, Clock.system(), auditSink);

mem.load();
mem.startSession(identity);

mem.recordTurn(playerInput, reply);                 // 保留原始证据

String block = mem.contextBlock(query, 900);        // 组装注入内容；检索不可用则返回空
List<ConversationTurn> recent = mem.recentTurns(6); // 最近 6 轮对话，供 prompt 使用

// ... 调用模型（prompt = 记忆块 + 最近对话 + 本轮输入）...
CandidateValidator.Result r = mem.submitCandidate(candidate);  // 模型输出经此校验
mem.endSession();                                   // 下线：摘要 + 梦 + 清理 + 落盘
```

> **只注入记忆块是不够的。** 记忆块回答"记得什么"，不回答"刚才聊到哪"。若 prompt 每轮只有记忆块而它本身变化不大，模型输入近乎恒定，输出必然重复——提高 temperature 也无法补救，它只增加随机性、不增加信息量。详见 [INTEGRATION.md](INTEGRATION.md)。

### 6.4 基本使用流程

```
1. 启动     new MemoryManager(dir, identity, clock, auditSink) → load()
2. 会话     startSession(identity)
3. 每轮     contextBlock() + recentTurns() → 调模型 → recordTurn() → submitCandidate()
4. 事件     recordServerEvent() / recordSocialTransmission()
5. 下线     endSession() → 后台整理（摘要 + 梦 + 清理）
6. 诊断     stats() / recall() / recallHistory()
```

线程模型：全部同步方法，接入方在虚拟线程或工作线程中调用即可。

## 七、存储与配置

### 7.1 存储

- 每 `uid + npcId` 一个 JSON：`<dir>/<uid>_<npcId>.json`，`schemaVersion = 3`。
- 写入：临时文件 + 原子替换；同分区单一写者（文件锁）。
- 读取失败时**拒绝覆盖**并返回诊断，不用空库盖掉原始数据。
- L3 情境不落盘；记录 id 由「层级 + 文本 + 记录时刻」派生。

### 7.2 集中配置

全部参数在 `config/memory.properties`，由 `MemoryConfig` 加载。除权重、阈值、半衰期、冷却外，以下**部署相关项**默认留空或为中性占位符，由接入方填写：

| 键 | 默认 | 用途 |
|---|---|---|
| `label.userSpeaker` | `user` | 原文层说话人前缀 |
| `label.assistantSpeaker` | `assistant` | 原文层回复前缀 |
| `label.subjectFallback` | `user` | 成长结论无主题标签时的占位 |
| `tag.dictionary` | 空 | 可选分词词典（逗号分隔） |
| `session.stopTags` | `user,assistant,player` | 不参与"做梦"的人称标签 |
| `hint.allowedCategories` | 三个中性类目 | 行为提示白名单类目 |
| `dream.tag` / `dream.textTemplate` | `dream` / 模板 | 后台梦境输出 |

逐项说明见 [CONFIG.md](CONFIG.md)。

## 八、工程结构

```
src/core/auth/       身份、时钟、可见性、转述授权契约（接口，不含实现）
src/core/store/      持久化、文件锁、候选提交、事件写入、种子导入
src/core/rules/      冲突、确认、衰减、归档、会话整理、后台 worker
src/core/retrieve/   资格过滤、检索排序、上下文组装
src/core/candidate/  候选格式校验（类型、依据、版本、权限）
src/core/growth/     成长三模板与自我检视
src/core/hint/       行为提示白名单与三状态
src/core/express/    念头、梦、表达资格与三维排序、功能性提醒
src/core/relay/      转述校验与转述链
src/core/audit/      四类审计事件
src/core/api/        门面 MemoryApi / MemoryManager
integration/         示例适配器与性能基准
config/              全部可调参数（单一来源）
data/                种子数据格式示例
test/                契约、规则、回归、可靠性测试
scripts/             验收、快速验证、静态巡检、覆盖率门禁
```

依赖方向：`api → retrieve / store / rules / candidate`；`store → model / auth`；`retrieve → model / store / express`。任何模块都不得反向依赖 `api`，只有 `core.store` 可以写持久化。

## 九、文档

| 文件 | 内容 |
|---|---|
| [ARCHITECTURE.md](ARCHITECTURE.md) | 五块边界与代码映射 |
| [INTEGRATION.md](INTEGRATION.md) | 服务器接入的八个触点 |
| [CONFIG.md](CONFIG.md) | 每个配置项的作用 |
| [KNOWN-LIMITS.md](KNOWN-LIMITS.md) | 已知限制与待办 |
| [CHANGELOG.md](CHANGELOG.md) | 版本变更 |

## 十、验证状态

| 项 | 结果 |
|---|---|
| `mvn clean verify` | 通过（67 个 core class） |
| JUnit | 31 项，0 失败 / 0 错误 / 0 跳过 |
| 核心行覆盖率 | 89.14%（门槛 70%） |
| `core.rules` 分支覆盖率 | 80.68%（门槛 80%） |

本地实现与自动化测试已完成。**真实服务器接入与线上冒烟未经验证**，参数为工程初值、未经剧情集标定。详见 [KNOWN-LIMITS.md](KNOWN-LIMITS.md)。

## 十一、明确不做

依赖索引、参数登记表、向量检索、相似度矩阵、学习型权重、消息队列、跨进程拆分。理由与触发条件见 [KNOWN-LIMITS.md](KNOWN-LIMITS.md)。

## 十二、许可

Apache-2.0。第三方：Gson 2.15.0（Apache-2.0）；JUnit 5 仅测试期（EPL-2.0）。
