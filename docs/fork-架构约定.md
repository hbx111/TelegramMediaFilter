# fork 架构约定（TelegramMediaFilter）

目的只有两个：**上游同步时冲突面最小**、**fork 功能能独立开关和独立测试**。

## 目录结构

```
TMessagesProj/src/main/java/com/hebo/tmf/
├── config/TmfConfig.java              # fork 唯一配置入口（独立 prefs: tmf_config）
├── filter/KeywordMatcher.java         # 纯逻辑：规则解析 + 匹配（不 import android.*）
├── filter/KeywordMasker.java          # 纯逻辑：等长打码
├── filter/KeywordFilterRuntime.java   # Android 接线层：配置快照 + MessageObject 判定
├── download/DownloadTaskInfo.java     # 纯逻辑：任务状态、测速平滑、失败码互折
├── download/DownloadTaskTracker.java  # 纯逻辑：fileName → 任务表（不 import android.*）
├── download/DownloadStore.java        # 持久化写路径：downloading_documents 表
├── download/DownloadQueue.java        # Android 接线层：三个列表 + FileLoader 钩子 + 入队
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

## 上游触点清单（下载队列：6 行字段 + 7 行钩子 + 27 行兼容委托）

阶段 2 把「持久化队列状态机」整块搬到 `com.hebo.tmf.download`，上游文件只剩钩子：

| 文件 | 触点 | 行数 | 说明 |
|---|---|---|---|
| `DownloadController` 字段区 | 三个列表改为引用 `DownloadQueue` 的同名列表 | 5 | 列表实例同一份，`clear()/addAll()` 语义不变 |
| `processNotification` | `downloadQueue.onProgress(...)` | 1 | 进度 / 测速 |
| `startDownloadFile` | `downloadQueue.onStart(...)` | 1 | 入队登记 |
| `onDownloadComplete` | `downloadQueue.onComplete(...)` | 1 | 清任务表、移出失败列表 |
| `onDownloadFail` | `downloadQueue.onFail(...)` | 1 | 整个方法体变一行 |
| `loadDownloadFiles` | `downloadQueue.loadFromStorage()` | 1 | 启动恢复 |
| `deleteRecentFiles` | `downloadQueue.deleteFiles(...)` | 1 | 删记录 + 删本地文件 |
| 兼容委托 | 9 个方法，每个方法体一行 `downloadQueue.xxx(...)` | 27 | 保持 UI 侧调用点不变 |

对比阶段 2 之前：`DownloadController` 里 200 余行状态机、5 个私有辅助方法、一个嵌套类、9 个常量，全部移出。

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
| ✅ 已完成（2026-11-22） | 下载队列状态机抽到 `com.hebo.tmf.download` | `DownloadController` 净减 352 行，只剩 12 行钩子 + 27 行兼容委托 |
| 阶段 3 | 媒体筛选（时长 / 缩略图开关）抽到 `com.hebo.tmf.media` | `SharedMediaLayout` 触点从 ~7 处降到 2 处 |
| 阶段 4 | `SharedConfig` 里 fork 加的开关并入 `TmfConfig` | 上游文件不再被配置污染 |

目标：把上游冲突文件从 22 个压到 ≤ 6 个。

## 下载队列的行为约定

- 列表：`downloadingFiles`（含暂停项，队首优先）/ `recentDownloadingFiles` / `failedDownloadingFiles`，三个都来自 `DownloadQueue`，`DownloadController` 里的同名字段是同一实例。
- 状态：0 下载中、1 完成、2 暂停、10 网络失败、11 存储失败、12 重试上限。上游只认 0/1，旧版本读到 2/10/11/12 会忽略该行，降级安全。
- 失败判定：`reason == 1`（用户主动取消）与未进下载库的临时文件不计失败。
- 暂停即断流：`cancelLoadFile(false)` 保留已下载分片，恢复时按同档位续传。
- 完成记录保留最近 1000 条（`DownloadTaskInfo.MAX_COMPLETED_RECORDS`），不再沿用上游的 100 条。
- 测速：250ms 采样窗口 + 1/4 权重指数平滑；进度回退（换链重算）只更新字节数、不改速度。
- 入队门面：`DownloadQueue.enqueue/prioritize/isDownloadAllowed`（原 `DownloadManagerService` 已并入此类，该类删除）。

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

下载队列的纯逻辑（45 条用例：首次回调不测速、250ms 采样、1/4 平滑、进度回退、剩余时间向上取整、
失败码三向互折、`obtain` 不改状态、`replaceAll` 替换语义）：

```bash
$JAVA_HOME/bin/javac -encoding UTF-8 -d /tmp/dltest/out \
  com/hebo/tmf/download/DownloadTaskInfo.java com/hebo/tmf/download/DownloadTaskTracker.java /tmp/dltest/Test.java
$JAVA_HOME/bin/java -Dfile.encoding=UTF-8 -cp /tmp/dltest/out Test   # PASSED 45 / FAILED 0
```

集成构建（本机内存 13.8G，须限并发）：

```bash
/home/he/tmf-build-13.2.2.sh    # 内含 ninja 并发垫片 + 内存看门狗
```
