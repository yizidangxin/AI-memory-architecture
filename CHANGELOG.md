# 更新记录

## 3.0.0 清理与去业务化

- **移除全部角色与世界观内容**：删除 `data/furina_seed.json`，改为 `data/seed.example.json`（仅格式示例，中性内容）。
- **解除源码硬编码**：`MemoryManager` / `MemoryStore` 无参构造默认 `npcId` 由 `"furina"` 改为 `"default"`；`MemoryWriter` 的说话人前缀、`GrowthEngine` 的主题占位、`SessionDigest` 的人称标签、`BehaviorHintPolicy` 的白名单类目、`ContextComposer` 的分节标题全部改为中性或可配置。
- **新增 `core.config.Labels`**：集中提供 `userLabel` / `assistantLabel` / `userPrefix` / `assistantPrefix` / `subjectFallback`，由配置注入。
- **`MemoryConfig` 新增 `text()` 与 `list()`**：支持文本与逗号分隔列表参数，空值回退到默认值。
- **新增配置项**：`label.*`、`tag.dictionary`、`session.stopTags`、`hint.allowedCategories`、`dream.tag`、`dream.textTemplate`。
- **修复 `ConfirmationService` 前缀剥离**：改为按配置的前缀名编译正则，不再硬编码中文前缀。
- **修复 `SessionDigest` 做梦回退**：未配置分词词典时改用摘要首句作为关键词，避免完全无法做梦。
- **删除冗余交付文件**：`ACCEPTANCE-REPORT.md`、`TEST-REPORT.md`、`PERFORMANCE-REPORT.md`、`DELIVERY-CHECKLIST.md`、`改造说明.md`、`工程说明.txt`、`README_原版.md`、vendored `build-dependency-gson-2.15.0.jar`，以及 `build/`、`target/` 构建产物。
- **脚本去本地依赖**：`verify.ps1` / `acceptance.ps1` / `inspect.ps1` 不再依赖 `build/tools` 与 `build/m2`，改为 `PATH` 上的 Maven 与 `~/.m2/repository`。
- **README 重写**：改为纯技术文档，含架构摘要、构建、运行、接入方案与基本使用流程。
- **替换通配 import**：16 个源文件原有的 `core.*` 通配 import 共引入 319 处无用类引用，改为按实际使用生成显式 import。
- **统一运行时消息语言**：`MemoryStore` / `MemoryManager` / `SessionDigest` 的异常与报告字符串原为中文，与其余英文接口不一致，已统一为英文。
- **补充中继测试**：`RelayService` 原覆盖率 27.3%，新增 `RelayServiceTest` 覆盖全部拒绝分支，现为 100%。
- **修复验收脚本的覆盖率口径**：`acceptance.ps1` 原先删除 surefire 产出的 `jacoco.exec`，改用硬编码的四个类重新测量，导致清单外的测试不被计入（新增 `RelayServiceTest` 后即漏报）。现改为直接使用 `pom.xml` 绑定的 JaCoCo 数据，两条门禁口径统一。
- **示例可运行**：新增 `examples` Maven profile 编译 `integration/`；此前文档给出的运行命令会抛 `ClassNotFoundException`。
- **脚本 Maven 解析**：`verify.ps1` / `acceptance.ps1` 支持 `MAVEN_HOME` / `M2_HOME` 回退，不再强制要求 `mvn` 在 `PATH` 上。
- 测试 31 项全部通过；核心行覆盖 89.14%，`core.rules` 分支覆盖 80.68%。

## 接入反馈修复（3.0.1）

依据服务器接入实测反馈修复，其中第一条是库自身的 API 缺陷。

- **新增 `MemoryApi.recentTurns(int)`**（重要）：库一直保存 L8 原文，却没有对外提供"最近 N 轮对话"的读取接口。接入方因此无法把对话历史放进 prompt，导致每轮模型输入几乎相同、回复高度重复。新增 `core.model.ConversationTurn` 记录类型与 `MemoryManager.recentTurns`，按时间正序返回最近若干轮，自动剥离说话人前缀，未配对的单边发言保留为半填空轮。
- **`Labels` 新增前缀剥离**：`stripUserPrefix` / `stripAssistantPrefix`，供历史渲染使用。
- **审计 logger 改名**：`MemoryObservability` 的 logger 由 `ainpc.memory` 改为 `core.memory`，去除遗留命名耦合。注意：`auditSink` 传 null 时库会回退到该 JUL logger，而不是完全静默；接入方若未见审计输出，应检查日志框架是否放行了 `core.memory`。
- **重复摘要不再算失败**：会话摘要与已有 ACTIVE 记录文本相同时，`SessionDigest` 原返回 `background candidate rejected: duplicate-active-record`，读起来像故障。现改为 `summary already present; skipped duplicate` 并照常清理原文；其他拒绝原因仍按失败返回。
- **`inspect.ps1` 去遗留检查**：原检查写死 `src/ainpc` 与 jar 内 `ainpc/` 前缀，改为通用规则（`src` 下只允许 `core` 包；jar 内不得有 `core/` 以外的 class）。删除原工程遗留的空目录 `src/ainpc/memory`。

### 不兼容变更

- `data/furina_seed.json` 已删除。使用方需提供自己的种子文件，格式见 `data/seed.example.json`。
- 未配置 `tag.dictionary` 时，原文层不再自动打标签。
- 未配置 `hint.allowedCategories` 时，默认类目为 `naming-preference` / `interaction-habit` / `tone-preference`。
- `npcId` 默认值由 `"furina"` 改为 `"default"`；依赖默认值的存量数据目录名会变化。

## 3.0.0（schema v3）

- Java 21 + Maven；Gson 2.15.0，JUnit 5 仅用于测试。
- 分区 JSON；加入候选校验、依据追踪、扫描式删除/失效、历史召回、虚构内容隔离。
- 加入检索与上下文预算、成长候选、行为提示生命周期、表达资格/冷却、转述契约、后台快照整理和四类审计。

schemaVersion 为 v3。没有旧数据迁移需求，未实现 v1/v2 自动转换；损坏或不支持的数据须诊断并拒绝覆盖。
