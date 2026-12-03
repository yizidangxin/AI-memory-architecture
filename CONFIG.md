# 配置说明

所有参数位于 `config/memory.properties`，由 `core.config.MemoryConfig` 加载。当前值是工程默认值，未经过固定剧情集标定；修改后应重跑回归与验收。

## 部署标签与内容注入

库不含角色、世界观或业务内容。以下键用于把部署方自己的词汇注入进来，未配置时全部使用中性占位：

| 参数 | 默认值 | 用途/影响 |
|---|---|---|
| label.userSpeaker | user | 原文层中玩家发言的前缀名，`MemoryWriter.recordTurn` 使用 |
| label.assistantSpeaker | assistant | 原文层中回复的前缀名 |
| label.subjectFallback | user | 成长结论无主题标签时的替代主语 |
| tag.dictionary | （空） | 原文预打标签的词表，逗号分隔；为空时不打任何标签 |
| session.stopTags | user,assistant,player | 后台做梦时排除的人称标签，避免生成同义反复的梦 |
| hint.allowedCategories | naming-preference,interaction-habit,tone-preference | 行为提示可自动生效的白名单类目 |
| dream.tag | dream | 梦境记录的标签 |
| dream.textTemplate | Recalled "%s" again in a dream... | 梦境文案模板，`%s` 为关键词 |

`BehaviorHintPolicy.PROHIBITED` 是对越权指令的正则拦截（中英文），属于安全规则而非可调参数，不在此配置。

## 衰减

| 参数 | 默认值 | 用途/影响 |
|---|---:|---|
| decay.l2.baseSeconds | 5184000 | L2 衰减基数（60 天） |
| decay.l4.baseSeconds | 1209600 | L4 衰减基数（14 天） |
| decay.l5.baseSeconds | 7200 | L5 衰减基数（2 小时） |
| decay.l6.baseSeconds | 259200 | L6 衰减基数（3 天） |
| decay.l7.baseSeconds | 2592000 | L7 衰减基数（30 天） |
| decay.l8.baseSeconds | 86400 | L8 衰减基数（24 小时） |
| strength.stabilityCapSeconds | 31536000 | 稳定度时间上限（365 天） |

当前默认只有 L8 启用 `DAILY_DECAY`；其余层由生命周期管理，不参与衰减。

## 检索打分

| 参数 | 默认值 | 用途/影响 |
|---|---:|---|
| ranking.long.relevanceWeight | 0.65 | 长期记忆相关性权重 |
| ranking.long.importanceWeight | 0.35 | 长期记忆重要度权重 |
| ranking.short.relevanceWeight | 0.45 | 短期记忆相关性权重 |
| ranking.short.importanceWeight | 0.20 | 短期记忆重要度权重 |
| ranking.short.freshnessWeight | 0.35 | 短期新近度权重 |
| ranking.short.freshnessTauSeconds | 21600 | 短期新近度时间常数（6 小时） |
| retrieval.minimumRelevance | 0.15 | 相关性绝对门槛 |
| retrieval.tagBonusEach | 0.10 | 单标签加分 |
| retrieval.tagBonusMax | 0.20 | 标签加分上限 |
| archive.longRetentionGate | 0.02 | 长期日常记忆的归档强度门槛 |
| archive.shortRetentionGate | 0.05 | 短期日常记忆的归档强度门槛 |

表达排序（`core.express.ExpressionSelector`）在资格通过后按 max(对话相关、场景相关、任务相关) 排序，同分依次按任务/承诺关联、重要度、冷却剩余、记录 ID 裁决。场景文本取自 L3 情境，任务上下文取自服务器提醒；任务标签集合 `任务/委托/承诺/约定/到期` 为代码常量（`ExpressionSelector.TASK_MARKERS`），不在此配置。

## 表达与念头

| 参数 | 默认值 | 用途/影响 |
|---|---:|---|
| expression.urgeThreshold | 0.70 | 表达触发门槛 |
| expression.initialUrge | 0.30 | 初始 urge |
| expression.urgePerHour | 0.02 | 每小时升温速率（乘 importance） |
| expression.maxPending | 5 | 未表达念头数量上限 |
| expression.surfacedKeepSeconds | 604800 | 已表达项目保留时长（7 天） |
| expression.cooldownSeconds | 259200 | 表达冷却时长（3 天） |

## 会话与上下文预算

| 参数 | 默认值 | 用途/影响 |
|---|---:|---|
| session.rawWindow | 40 | 整理读取窗口（L8 滑窗上限） |
| session.summarySentences | 3 | 摘要目标句数 |
| context.capL0 | 180 | L0 约束分节字符预算 |
| context.capL1 | 60 | L1 世界分节字符预算 |
| context.capL2 | 150 | L2 关系分节字符预算 |
| context.capL4 | 200 | L4 事件分节字符预算 |
| context.capL5 | 30 | L5 情绪分节字符预算 |
| context.capL6 | 60 | L6 念头分节字符预算 |
| context.capL7 | 150 | L7 摘要分节字符预算 |
| context.capL8 | 130 | L8 原文分节字符预算 |
| context.totalBudgetChars | 900 | 记忆上下文总字符预算，不等于 tokenizer token |
| candidate.maxL2Chars | 40 | L2 候选文本长度上限 |
| candidate.maxL4Chars | 60 | L4 候选文本长度上限 |

## 加载顺序

1. 系统属性 `-Dmemory.config=<path>` 指定的文件；
2. 相对路径 `config/memory.properties`；
3. classpath 根部的 `/memory.properties`（打包进 jar 时使用）。

数值解析失败会抛 `IllegalArgumentException` 并在消息中带上键名和原值；文本键为空时回退到默认值。

最终以 `MemoryConfig` 的读取和校验行为为准。
