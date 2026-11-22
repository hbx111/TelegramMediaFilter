package com.hebo.tmf.download;

import java.util.HashMap;
import java.util.Map;

/**
 * 下载任务表：以 {@code MessageObject.getFileName()} 为键，保存每个任务的 {@link DownloadTaskInfo}。
 *
 * <p>纯 Java，不依赖 Android / Telegram。并发约定：只在主线程读写（与旧实现一致）。
 */
public class DownloadTaskTracker {

    private final HashMap<String, DownloadTaskInfo> tasks = new HashMap<>();

    public DownloadTaskInfo get(String fileName) {
        if (fileName == null) {
            return null;
        }
        return tasks.get(fileName);
    }

    public int size() {
        return tasks.size();
    }

    /** 取任务，不存在则新建（不改变已有任务的状态）。 */
    public DownloadTaskInfo obtain(String fileName, long totalBytes) {
        if (fileName == null) {
            return null;
        }
        DownloadTaskInfo info = tasks.get(fileName);
        if (info == null) {
            info = new DownloadTaskInfo();
            tasks.put(fileName, info);
        }
        if (totalBytes > 0) {
            info.totalBytes = totalBytes;
        }
        return info;
    }

    /**
     * 登记一个正在下载的任务。已存在时复用原对象并重置为下载中，避免 UI 持有的引用失效。
     */
    public DownloadTaskInfo start(String fileName, long totalBytes) {
        DownloadTaskInfo info = obtain(fileName, totalBytes);
        if (info != null) {
            info.applyState(DownloadTaskInfo.STATE_DOWNLOADING, 0);
        }
        return info;
    }

    public DownloadTaskInfo put(String fileName, DownloadTaskInfo info) {
        if (fileName == null || info == null) {
            return null;
        }
        tasks.put(fileName, info);
        return info;
    }

    /** 进度回调：只有「下载中」的任务参与测速，暂停 / 失败的任务一律忽略。 */
    public void onProgress(String fileName, long downloadedBytes, long totalBytes, long now) {
        DownloadTaskInfo info = get(fileName);
        if (info == null || info.state != DownloadTaskInfo.STATE_DOWNLOADING) {
            return;
        }
        info.onProgress(downloadedBytes, totalBytes, now);
    }

    public void remove(String fileName) {
        if (fileName == null) {
            return;
        }
        tasks.remove(fileName);
    }

    public void clear() {
        tasks.clear();
    }

    /** 用从数据库读出的任务表整体替换（先 clear 再 putAll 语义）。 */
    public void replaceAll(Map<String, DownloadTaskInfo> loaded) {
        tasks.clear();
        if (loaded != null && !loaded.isEmpty()) {
            tasks.putAll(loaded);
        }
    }

    /** 只读快照，供调试 / 日志使用。 */
    public Map<String, DownloadTaskInfo> snapshot() {
        return new HashMap<>(tasks);
    }
}
