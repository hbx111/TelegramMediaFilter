package com.hebo.tmf.download;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DownloadController;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 下载队列的接线层：三个列表 + 任务表 + 持久化，按账号隔离。
 *
 * <p>职责边界：
 * <ul>
 *   <li>{@link DownloadTaskInfo} / {@link DownloadTaskTracker}：纯状态机与测速，不碰 Android；</li>
 *   <li>{@link DownloadStore}：只负责把状态写回 {@code downloading_documents}；</li>
 *   <li>本类：把两者接到 {@code FileLoader} / {@code MessagesStorage} / {@code NotificationCenter} 上。</li>
 * </ul>
 *
 * <p>上游 {@code DownloadController} 里只留一行委托，同步上游时的冲突面因此从「200 多行状态机」
 * 缩到「十几行钩子」。
 *
 * <p>线程约定：除 {@link #loadFromStorage()} 的读库部分外，其余方法与旧实现一致，只在主线程调用。
 */
public final class DownloadQueue {

    private static final DownloadQueue[] instances = new DownloadQueue[UserConfig.MAX_ACCOUNT_COUNT];

    public static DownloadQueue getInstance(int account) {
        DownloadQueue instance = instances[account];
        if (instance == null) {
            synchronized (DownloadQueue.class) {
                instance = instances[account];
                if (instance == null) {
                    instances[account] = instance = new DownloadQueue(account);
                }
            }
        }
        return instance;
    }

    /** 正在下载 / 已暂停，顺序即队列优先级（新任务插队首）。 */
    public final ArrayList<MessageObject> downloadingFiles = new ArrayList<>();
    /** 最近完成。 */
    public final ArrayList<MessageObject> recentDownloadingFiles = new ArrayList<>();
    /** 失败，可重试。 */
    public final ArrayList<MessageObject> failedDownloadingFiles = new ArrayList<>();

    private final int currentAccount;
    private final DownloadTaskTracker tracker = new DownloadTaskTracker();
    private final DownloadStore store;

    private DownloadQueue(int currentAccount) {
        this.currentAccount = currentAccount;
        this.store = new DownloadStore(currentAccount);
    }

    // ------------------------------------------------------------------ 读

    /** 任务快照；未登记过的文档返回 null（调用方需按「未知状态」处理）。 */
    public DownloadTaskInfo getTaskInfo(MessageObject messageObject) {
        if (messageObject == null) {
            return null;
        }
        return tracker.get(messageObject.getFileName());
    }

    public boolean isPaused(MessageObject messageObject) {
        DownloadTaskInfo info = getTaskInfo(messageObject);
        return info != null && info.state == DownloadTaskInfo.STATE_PAUSED;
    }

    /** 失败列表副本。旧实现会把 isDownloadingFile 置位，保持原样以便列表项显示进度样式。 */
    public void getFailedFiles(ArrayList<MessageObject> result) {
        result.clear();
        result.addAll(failedDownloadingFiles);
        for (int i = 0; i < result.size(); i++) {
            result.get(i).isDownloadingFile = true;
        }
    }

    public List<MessageObject> copyOf(List<MessageObject> source) {
        return new ArrayList<>(source);
    }

    // ------------------------------------------------------------ FileLoader 钩子

    /** 新任务入队（{@code startDownloadFile} 里 downloadingFiles.add 之前调用）。 */
    public void onStart(MessageObject messageObject) {
        if (messageObject == null) {
            return;
        }
        TLRPC.Document document = messageObject.getDocument();
        removeDocument(failedDownloadingFiles, document);
        tracker.start(messageObject.getFileName(), document == null ? 0 : document.size);
    }

    /** 进度回调（主线程）。 */
    public void onProgress(String fileName, long downloadedBytes, long totalBytes) {
        tracker.onProgress(fileName, downloadedBytes, totalBytes, System.currentTimeMillis());
    }

    /** 完成：清任务表、从失败列表移除（列表增删仍由上游方法负责）。 */
    public void onComplete(MessageObject messageObject) {
        if (messageObject == null) {
            return;
        }
        tracker.remove(messageObject.getFileName());
        removeDocument(failedDownloadingFiles, messageObject.getDocument());
    }

    /**
     * 失败：移出下载/最近列表，进失败列表，状态落库。
     *
     * <p>{@code reason == 1} 是「用户主动取消」，不算失败；未进下载库的临时下载也不记。
     */
    public void onFail(MessageObject messageObject, int reason) {
        if (messageObject == null || messageObject.getDocument() == null
                || !messageObject.putInDownloadsStore || reason == 1) {
            return;
        }
        final TLRPC.Document document = messageObject.getDocument();
        AndroidUtilities.runOnUIThread(() -> {
            removeDocument(downloadingFiles, document);
            removeDocument(recentDownloadingFiles, document);
            if (!containsDocument(failedDownloadingFiles, document)) {
                failedDownloadingFiles.add(0, messageObject);
            }
            DownloadTaskInfo info = tracker.obtain(messageObject.getFileName(), document.size);
            if (info != null) {
                info.applyState(DownloadTaskInfo.STATE_FAILED, reason);
            }
            NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.onDownloadingFilesChanged);
            if (reason == DownloadTaskInfo.FAILURE_REASON_STORAGE) {
                LaunchActivity.checkFreeDiscSpaceStatic(2);
            }
        });
        store.persistState(document, DownloadTaskInfo.stateForFailureReason(reason));
    }

    // --------------------------------------------------------------- 用户操作

    public void pause(MessageObject messageObject) {
        if (messageObject == null || messageObject.getDocument() == null
                || !containsDocument(downloadingFiles, messageObject.getDocument())) {
            return;
        }
        DownloadTaskInfo info = tracker.obtain(messageObject.getFileName(), messageObject.getDocument().size);
        if (info != null) {
            info.applyState(DownloadTaskInfo.STATE_PAUSED, 0);
        }
        store.persistState(messageObject.getDocument(), DownloadTaskInfo.STATE_PAUSED);
        FileLoader.getInstance(currentAccount).cancelLoadFile(messageObject.getDocument(), false);
        NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.onDownloadingFilesChanged);
    }

    public void resume(MessageObject messageObject) {
        if (messageObject == null || messageObject.getDocument() == null) {
            return;
        }
        final TLRPC.Document document = messageObject.getDocument();
        removeDocument(failedDownloadingFiles, document);
        removeDocument(recentDownloadingFiles, document);
        if (!containsDocument(downloadingFiles, document)) {
            downloadingFiles.add(0, messageObject);
        }
        messageObject.putInDownloadsStore = true;
        DownloadTaskInfo info = tracker.obtain(messageObject.getFileName(), document.size);
        if (info != null) {
            info.applyState(DownloadTaskInfo.STATE_DOWNLOADING, 0);
        }
        store.persistState(document, DownloadTaskInfo.STATE_DOWNLOADING);
        FileLoader.getInstance(currentAccount).loadFile(document, messageObject, FileLoader.PRIORITY_NORMAL_UP, 0);
        DownloadController.getInstance(currentAccount).updateFilesLoadingPriority();
        NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.onDownloadingFilesChanged);
    }

    public void retry(MessageObject messageObject) {
        resume(messageObject);
    }

    public void pauseAll() {
        ArrayList<MessageObject> copy = new ArrayList<>(downloadingFiles);
        for (int i = 0; i < copy.size(); i++) {
            if (FileLoader.getInstance(currentAccount).isLoadingFile(copy.get(i).getFileName())) {
                pause(copy.get(i));
            }
        }
    }

    public void resumeAll() {
        ArrayList<MessageObject> copy = new ArrayList<>(downloadingFiles);
        for (int i = 0; i < copy.size(); i++) {
            if (!FileLoader.getInstance(currentAccount).isLoadingFile(copy.get(i).getFileName())) {
                resume(copy.get(i));
            }
        }
    }

    public void retryAllFailed() {
        ArrayList<MessageObject> copy = new ArrayList<>(failedDownloadingFiles);
        for (int i = 0; i < copy.size(); i++) {
            retry(copy.get(i));
        }
    }

    /** 删除下载记录：先从三个列表里摘掉，再交给存储层删库删文件。 */
    public void deleteFiles(ArrayList<MessageObject> messageObjects) {
        ArrayList<MessageObject> filesToDelete = new ArrayList<>();
        for (int i = 0; i < messageObjects.size(); i++) {
            boolean found = false;
            for (int j = 0; j < recentDownloadingFiles.size(); j++) {
                if (messageObjects.get(i).getId() == recentDownloadingFiles.get(j).getId() && recentDownloadingFiles.get(j).getDialogId() == messageObjects.get(i).getDialogId()) {
                    recentDownloadingFiles.remove(j);
                    found = true;
                    break;
                }
            }
            if (!found) {
                for (int j = 0; j < downloadingFiles.size(); j++) {
                    if (messageObjects.get(i).getId() == downloadingFiles.get(j).getId() && downloadingFiles.get(j).getDialogId() == messageObjects.get(i).getDialogId()) {
                        downloadingFiles.remove(j);
                        found = true;
                        break;
                    }
                }
            }
            if (!found) {
                for (int j = 0; j < failedDownloadingFiles.size(); j++) {
                    if (messageObjects.get(i).getId() == failedDownloadingFiles.get(j).getId() && failedDownloadingFiles.get(j).getDialogId() == messageObjects.get(i).getDialogId()) {
                        failedDownloadingFiles.remove(j);
                        break;
                    }
                }
            }
            MessageObject messageObject = messageObjects.get(i);
            messageObject.putInDownloadsStore = false;
            tracker.remove(messageObject.getFileName());
            if (messageObject.getDocument() != null) {
                FileLoader.getInstance(currentAccount).cancelLoadFile(messageObject.getDocument(), true);
                FileLoader.getInstance(currentAccount).deletePartialDownloadFiles(messageObject.getDocument());
                filesToDelete.add(messageObject);
            }
        }
        NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.onDownloadingFilesChanged);
        store.deleteRecords(filesToDelete);
    }

    // ------------------------------------------------------------------ 入队

    /** 用户点「下载」走这里：先做权限/内容限制校验，再交给 FileLoader。 */
    public boolean enqueue(MessageObject messageObject) {
        return enqueue(messageObject, FileLoader.PRIORITY_NORMAL);
    }

    public boolean enqueue(MessageObject messageObject, int priority) {
        if (!isDownloadAllowed(messageObject)) {
            return false;
        }
        messageObject.putInDownloadsStore = true;
        FileLoader.getInstance(currentAccount).loadFile(messageObject.getDocument(), messageObject, priority, 0);
        return true;
    }

    public boolean prioritize(MessageObject messageObject) {
        return enqueue(messageObject, FileLoader.PRIORITY_HIGH);
    }

    public boolean isDownloadAllowed(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null || messageObject.getDocument() == null) {
            return false;
        }
        return !messageObject.messageOwner.noforwards
                && !MessagesController.getInstance(currentAccount).isPeerNoForwards(messageObject.getDialogId())
                && !messageObject.isRoundOnce()
                && !messageObject.isVoiceOnce();
    }

    // ------------------------------------------------------------ 启动时恢复

    /** 从 {@code downloading_documents} 恢复三个列表与任务表（原 loadDownloadingFiles 的实体）。 */
    public void loadFromStorage() {
        MessagesStorage.getInstance(currentAccount).getStorageQueue().postRunnable(() -> {
            ArrayList<MessageObject> downloadingMessages = new ArrayList<>();
            ArrayList<MessageObject> recentlyDownloadedMessages = new ArrayList<>();
            ArrayList<MessageObject> failedMessages = new ArrayList<>();
            HashMap<String, DownloadTaskInfo> loadedTaskInfos = new HashMap<>();
            try {
                MessagesStorage storage = MessagesStorage.getInstance(currentAccount);
                storage.getDatabase().executeFast("DELETE FROM downloading_documents WHERE state = 1 AND rowid NOT IN (SELECT rowid FROM downloading_documents WHERE state = 1 ORDER BY date DESC LIMIT " + DownloadTaskInfo.MAX_COMPLETED_RECORDS + ")").stepThis().dispose();
                SQLiteCursor cursor = storage.getDatabase().queryFinalized("SELECT data, state FROM downloading_documents ORDER BY date DESC");
                while (cursor.next()) {
                    NativeByteBuffer data = cursor.byteBufferValue(0);
                    int state = cursor.intValue(1);
                    if (data != null) {
                        TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                        if (message != null) {
                            message.readAttachPath(data, UserConfig.getInstance(currentAccount).clientUserId);
                            MessageObject messageObject = new MessageObject(currentAccount, message, false, false);
                            messageObject.putInDownloadsStore = true;
                            if (state == DownloadTaskInfo.STATE_DOWNLOADING || state == DownloadTaskInfo.STATE_PAUSED) {
                                downloadingMessages.add(messageObject);
                                DownloadTaskInfo info = new DownloadTaskInfo();
                                info.state = state;
                                if (messageObject.getDocument() != null) {
                                    info.totalBytes = messageObject.getDocument().size;
                                }
                                loadedTaskInfos.put(messageObject.getFileName(), info);
                            } else if (state == DownloadTaskInfo.STATE_COMPLETED) {
                                recentlyDownloadedMessages.add(messageObject);
                            } else if (state >= DownloadTaskInfo.STATE_FAILED) {
                                failedMessages.add(messageObject);
                                DownloadTaskInfo info = new DownloadTaskInfo();
                                info.state = DownloadTaskInfo.STATE_FAILED;
                                info.failureReason = DownloadTaskInfo.failureReasonForState(state);
                                if (messageObject.getDocument() != null) {
                                    info.totalBytes = messageObject.getDocument().size;
                                }
                                loadedTaskInfos.put(messageObject.getFileName(), info);
                            }
                        }
                        data.reuse();
                    }
                }
                cursor.dispose();
            } catch (Exception e) {
                FileLog.e(e);
            }

            FileLoader loader = FileLoader.getInstance(currentAccount);
            loader.checkMediaExistance(downloadingMessages);
            loader.checkMediaExistance(recentlyDownloadedMessages);
            loader.checkMediaExistance(failedMessages);

            AndroidUtilities.runOnUIThread(() -> {
                downloadingFiles.clear();
                downloadingFiles.addAll(downloadingMessages);
                recentDownloadingFiles.clear();
                recentDownloadingFiles.addAll(recentlyDownloadedMessages);
                failedDownloadingFiles.clear();
                failedDownloadingFiles.addAll(failedMessages);

                tracker.replaceAll(loadedTaskInfos);
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.onDownloadingFilesChanged);
            });
        });
    }

    // ---------------------------------------------------------------- 列表工具

    static boolean containsDocument(ArrayList<MessageObject> messages, TLRPC.Document document) {
        if (document == null) {
            return false;
        }
        for (int i = 0; i < messages.size(); i++) {
            TLRPC.Document itemDocument = messages.get(i).getDocument();
            if (itemDocument != null && itemDocument.id == document.id && itemDocument.dc_id == document.dc_id) {
                return true;
            }
        }
        return false;
    }

    static void removeDocument(ArrayList<MessageObject> messages, TLRPC.Document document) {
        if (document == null) {
            return;
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            TLRPC.Document itemDocument = messages.get(i).getDocument();
            if (itemDocument != null && itemDocument.id == document.id && itemDocument.dc_id == document.dc_id) {
                messages.remove(i);
            }
        }
    }
}
