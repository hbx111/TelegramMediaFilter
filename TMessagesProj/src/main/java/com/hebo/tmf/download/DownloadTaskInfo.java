package com.hebo.tmf.download;

/**
 * 单个下载任务的状态快照。
 *
 * <p>纯 Java：不依赖 Android，也不依赖 Telegram 的任何类，可以直接 javac 编译跑用例。
 * 所有时间参数都由调用方传入（毫秒时间戳），方便测试。
 */
public class DownloadTaskInfo {

    /** 正在下载（FileLoader 有活动的 range 请求）。 */
    public static final int STATE_DOWNLOADING = 0;
    /** 已完成，记录保留在「最近下载」里。 */
    public static final int STATE_COMPLETED = 1;
    /** 用户主动暂停：记录保留，可续传。 */
    public static final int STATE_PAUSED = 2;
    /** 失败（网络错误 / 文件不可用）。 */
    public static final int STATE_FAILED = 10;
    /** 失败：磁盘空间不足或存储不可写。 */
    public static final int STATE_FAILED_STORAGE = 11;
    /** 失败：服务器重试次数已达上限。 */
    public static final int STATE_FAILED_RETRY_LIMIT = 12;

    /**
     * 已完成的下载记录是「用户资产」，不能像播放器缓存一样只保留最近 100 条。
     * 保留 1000 条既覆盖长期下载历史，也避免无限增长拖慢启动。
     */
    public static final int MAX_COMPLETED_RECORDS = 1000;

    /** 速度采样窗口：低于这个间隔的进度回调不参与速度计算，避免抖动。 */
    public static final long SPEED_SAMPLE_INTERVAL_MS = 250L;

    /** 与 {@code FileLoader} 的失败码对齐：0 网络/文件错误，-1 存储不可写，2 重试上限。 */
    public static final int FAILURE_REASON_NETWORK = 0;
    public static final int FAILURE_REASON_STORAGE = -1;
    public static final int FAILURE_REASON_RETRY_LIMIT = 2;

    public int state;
    public int failureReason;
    public long downloadedBytes;
    public long totalBytes;
    public long bytesPerSecond;
    public long estimatedSeconds;
    public long lastProgressTime;

    private long lastSampleBytes;
    private long lastSampleTime;

    public boolean isPaused() {
        return state == STATE_PAUSED;
    }

    public boolean isFailed() {
        return state >= STATE_FAILED;
    }

    public boolean isActive() {
        return state == STATE_DOWNLOADING || state == STATE_PAUSED;
    }

    /** 切换状态并清空测速样本（暂停 / 失败 / 重新开始都要重置，否则会显示旧速度）。 */
    public void applyState(int newState, int newFailureReason) {
        state = newState;
        failureReason = newFailureReason;
        resetTransferSample();
    }

    public void resetTransferSample() {
        bytesPerSecond = 0;
        estimatedSeconds = 0;
        lastProgressTime = 0;
        lastSampleBytes = 0;
        lastSampleTime = 0;
    }

    /**
     * 记录一次进度回调并更新瞬时速度（指数平滑，权重 1/4）与剩余时间。
     *
     * <p>与旧实现逐条等价：只有在采样间隔达到 {@link #SPEED_SAMPLE_INTERVAL_MS}
     * 且进度未回退时才计算速度；采样基准同样按该间隔推进。
     */
    public void onProgress(long downloaded, long total, long now) {
        downloadedBytes = downloaded;
        totalBytes = total;
        lastProgressTime = now;

        boolean sampled = lastSampleTime > 0 && now - lastSampleTime >= SPEED_SAMPLE_INTERVAL_MS;
        if (sampled && downloaded >= lastSampleBytes) {
            long instantSpeed = (downloaded - lastSampleBytes) * 1000L / Math.max(1L, now - lastSampleTime);
            if (instantSpeed > 0) {
                bytesPerSecond = bytesPerSecond == 0 ? instantSpeed : (bytesPerSecond * 3 + instantSpeed) / 4;
                estimatedSeconds = total > downloaded
                        ? (total - downloaded + bytesPerSecond - 1) / bytesPerSecond
                        : 0;
            }
        }
        if (lastSampleTime == 0 || now - lastSampleTime >= SPEED_SAMPLE_INTERVAL_MS) {
            lastSampleBytes = downloaded;
            lastSampleTime = now;
        }
    }

    /** FileLoader 的失败码 → 持久化用的 state 值。 */
    public static int stateForFailureReason(int reason) {
        if (reason == FAILURE_REASON_STORAGE) {
            return STATE_FAILED_STORAGE;
        } else if (reason == FAILURE_REASON_RETRY_LIMIT) {
            return STATE_FAILED_RETRY_LIMIT;
        }
        return STATE_FAILED;
    }

    /** 持久化的 state 值 → FileLoader 的失败码（用于重试时还原失败原因）。 */
    public static int failureReasonForState(int state) {
        if (state == STATE_FAILED_STORAGE) {
            return FAILURE_REASON_STORAGE;
        } else if (state == STATE_FAILED_RETRY_LIMIT) {
            return FAILURE_REASON_RETRY_LIMIT;
        }
        return FAILURE_REASON_NETWORK;
    }
}
