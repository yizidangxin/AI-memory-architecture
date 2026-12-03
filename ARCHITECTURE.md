# 架构说明

## 五块结构对应

| 块 | 当前代码 | 边界 |
|---|---|---|
| 服务端授权（外部依赖） | `core.auth` | 身份、可见性、转述授权契约；真实实现必须来自服务器。 |
| 记忆核心 | `core.store`、`core.rules`、`core.model`、`core.api` | 分区 JSON、候选提交、冲突/生命周期/衰减/删除；store writer 是唯一持久化入口。 |
| 上下文组装 | `core.retrieve`、`core.express` | 只读检索、资格过滤、排序、可见字段裁剪、预算组装。 |
| 生成与候选校验 | 外部模型调用及 `core.candidate`、`core.growth`、`core.hint`、`core.relay` | 模型输出视为不可信，经候选入口验证后提交；核心不调用模型。 |
| 单个后台整理器 | `core.rules.BackgroundMaintenanceWorker`、`SessionDigest` | 快照版本校验、幂等整理；旧快照不能覆盖新状态。 |

`MemoryManager` 是接入门面，编排模块而不实现持久化、检索算法或表达策略。九层 `MemoryLayer` 是记录分类，不是九个架构模块。检索只读，模型和服务器不能直接写 store。

## 数据与规则

- JSON schemaVersion 为 v3，按 uid/npcId 分区；没有旧版数据迁移。
- 强度和新近度按事件与时间重算；确认事件留证据。重复陈述、检索和注入不作为确认。
- 普通检索排除无效、归档、过期和未来记录；历史召回仍限制分区与硬过期。
- 纠正/删除按 evidenceIds 扫描派生内容并写删除标记；当前不建依赖索引。
- 梦为虚构，不作为事实或成长依据；行为提示有白名单与生命周期。
- 文件原子替换；损坏时拒绝覆盖并返回诊断错误。

## 表达择一与行为提示

- 表达资格（`core.express.ExpressionPolicy`）是纯布尔项：权限、有效期、冷却、对象在场或可联系、本轮未表达、类型允许、来源有效。
- 合格后由 `core.express.ExpressionSelector` 排序：取 max(对话相关、场景相关、任务相关)；同分依次按任务/承诺关联、重要度、冷却剩余、记录 ID 裁决，每轮最多一条。场景来自 L3 情境文本，任务上下文来自服务器提供的提醒。
- 行为提示（`core.hint.BehaviorHintPolicy`）严格三态：`DRAFT → ACTIVE → RETIRED`。候选先入 `DRAFT`，白名单通过后自动 `ACTIVE`；成长更新只置 `needsReview` 不改写；来源失效由 `store.invalidateCascade` 触发 `RETIRED`。
- 依据被替代（`UPDATE`）时，`store.reviewDependents` 按依据编号传递扫描派生项并置 `needsReview`；纠正（`INVALIDATE`）与删除仍走失效级联，保证可复现地清除。
- 记录 id 由「层级 + 文本 + 记录时刻」派生，避免同文本的原文证据与事实记录共用 id 而定位串对象。

## 可替换的部署项

库不含角色、世界观或业务设定。以下内容通过 `config/memory.properties` 注入，未配置时使用中性占位：

| 键 | 影响 |
|---|---|
| `label.userSpeaker` / `label.assistantSpeaker` | 原文层说话人前缀（`MemoryWriter`） |
| `label.subjectFallback` | 成长结论的主题占位（`GrowthEngine`） |
| `tag.dictionary` | 原文预打标签词典（`SeedImporter`），默认空 |
| `session.stopTags` | 后台做梦时排除的人称标签（`SessionDigest`） |
| `hint.allowedCategories` | 行为提示白名单类目（`BehaviorHintPolicy`） |
| `dream.tag` / `dream.textTemplate` | 梦境输出的标签与文案模板（`SessionDigest`） |

`ContextComposer` 的分节标题为「【底线】」「【此刻】」「【世界】」「【关系】」「【记得的事】」「【从前】」「【刚才】」「【主观念头或梦境，仅作模糊灵感】」，均为中性分类名。

本地接口不验证真实登录票据、事件来源或线上场景权限；`FakeServerAdapter` 仅证明本地示例可运行。
