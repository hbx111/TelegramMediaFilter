# fork 架构约定（TelegramMediaFilter）

目的只有两个：**上游同步时冲突面最小**、**fork 功能能独立开关和独立测试**。

## 目录结构

```
TMessagesProj/src/main/java/com/hebo/tmf/
├── config/TmfConfig.java              # fork 唯一配置入口（独立 prefs: tmf_config）
├── filter/KeywordMatcher.java         # 纯逻辑：规则解析 + 匹配（不 import android.*）
├── filter/KeywordMasker.java          # 纯逻辑：等长打码
├── filter/KeywordFilterRuntime.java   # Android 接线层：配置快照 + MessageObject 判定
└── ui/KeywordFilterActivity.java      # 设置页（BaseFragment + simpleActionBar）
```

## 三条规矩

1. **功能代码进 `com.hebo.tmf`**：上游文件里只允许出现**一行委托调用**，并在同一行写 `// fork:` 注释。上游文件改动越少，rebase 冲突越少。
2. **配置只走 `TmfConfig`**：不再往 `SharedConfig` 里加 fork 字段。`TmfConfig` 写自己的 prefs，任何写入都会 `revision++`，运行时据此整份重建快照。
3. **纯逻辑与 Android 分离**：`KeywordMatcher` / `KeywordMasker` 不 import `android.*`，可以直接 `javac` 编译跑用例，不需要模拟器。

## 上游触点清单（关键词过滤，共 5 处）

| 文件 | 触点 | 行数 | 说明 |
|---|---|---|---|
| `MessageObject.updateMessageText` | 末尾调用 `maskIfNeeded` | 2 | 正文打码 |
| `MessageObject.generateCaption` | 末尾调用 `maskIfNeeded` | 2 | 媒体说明打码 |
| `NotificationsController.appendMessage` | 开头提前 return | 4 | 命中不推送 |
| `ThemeActivity` | 注册 row / 点击 / 渲染 | ~10 | 设置入口 |
| 无 | — | — | 引擎、配置、UI 全在自有包 |

**打码必须等长**：Telegram 在消息气泡里按 `messageOwner.entities` 的偏移给文本套样式，长度一变就可能越界崩溃。`KeywordMasker` 逐字符替换成 `•`（保留换行），长度与原文一致。

## 新增一个 fork 功能的 checklist

1. 纯逻辑先写成 `com.hebo.tmf.<feature>` 下不依赖 Android 的类；
2. 用 `javac` + 临时用例脚本验证（参见本文末的测试片段）；
3. 配置项加进 `TmfConfig`，记得 `revision++`；
4. 上游触点控制在每文件 3 行内，加 `// fork:` 注释；
5. 设置入口：能在 `ThemeActivity` 加一行就加一行，需要独立页面时继承 `BaseFragment` + `useSimpleActionBar()`；
6. 跑 `assembleAfatFast` 验证编译，再合并提交。

## 迁移计划（把既有 fork 改动也收敛）

当前 master 相对上游：32 个文件、+3394/−550，其中 27 个是直接改上游文件。关键词过滤已经按新约定落地，作为样板，后续按阶段迁移：

| 阶段 | 内容 | 预期收益 |
|---|---|---|
| ✅ 已完成 | 关键词过滤按 `com.hebo.tmf.*` 落地 | 样板 + 5 个触点 |
| 阶段 2 | `DownloadController` 的持久化队列状态机抽到 `com.hebo.tmf.download` | 上游只留 `queueForDownload` 委托 |
| 阶段 3 | 媒体筛选（时长 / 缩略图开关）抽到 `com.hebo.tmf.media` | `SharedMediaLayout` 触点从 ~7 处降到 2 处 |
| 阶段 4 | `SharedConfig` 里 fork 加的开关并入 `TmfConfig` | 上游文件不再被配置污染 |

目标：把上游冲突文件从 22 个压到 ≤ 6 个。

## 关键词过滤的行为约定

- 规则：每行一条；`#` 注释；`!` 前缀为白名单（命中则这条不过滤）。
- 匹配：`包含` / `整词`（Unicode 字母数字边界）/ `正则`；大小写不敏感，NFKC 折叠。
- 西里尔/拉丁互折默认开：`мамба` 能命中 `mamba`，反之亦然。
- 作用范围：默认全部会话；可分别跳过机器人 / 群组 / 频道 / 私聊。
- 命中动作：正文等长打码（客户端渲染层）+ 不进推送队列。
- **不删除消息**：原文始终在 `messageOwner.message` 里，关开关或重进聊天即恢复。
- 自己发出的消息、服务消息（入群/改标题等）不参与过滤。

## 测试

纯逻辑（20 条用例：translit 双向、整词边界、正则、非法正则报错、白名单优先、等长打码）：

```bash
export JAVA_HOME=/home/he/jdk/jdk-17.0.20.1+1
cd TMessagesProj/src/main/java
$JAVA_HOME/bin/javac -encoding UTF-8 -d /tmp/kwtest/out \
  com/hebo/tmf/filter/KeywordMatcher.java com/hebo/tmf/filter/KeywordMasker.java /tmp/kwtest/Test.java
$JAVA_HOME/bin/java -Dfile.encoding=UTF-8 -cp /tmp/kwtest/out Test
```

集成构建（本机内存 13.8G，须限并发）：

```bash
/home/he/tmf-build-13.2.2.sh    # 内含 ninja 并发垫片 + 内存看门狗
```
