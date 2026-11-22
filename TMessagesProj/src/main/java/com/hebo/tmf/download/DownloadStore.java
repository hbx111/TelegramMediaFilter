package com.hebo.tmf.download;

import org.telegram.SQLite.SQLitePreparedStatement;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;

/**
 * 下载队列的持久化写路径。
 *
 * <p>表 {@code downloading_documents} 是上游自带的（data / hash / id / state / date），
 * fork 只是把 state 的取值语义扩成：0 下载中、1 完成、2 暂停、10 网络失败、
 * 11 存储失败、12 重试上限。上游代码只认 0/1，旧版本 App 读到 2/10/11/12
 * 会当成「既非下载中也非完成」而忽略，因此扩展取值对降级是安全的。
 *
 * <p>所有写操作都投递到 MessagesStorage 的存储队列，不阻塞 UI 线程。
 */
public final class DownloadStore {

    private final int currentAccount;

    public DownloadStore(int currentAccount) {
        this.currentAccount = currentAccount;
    }

    /** 只更新状态与时间戳；行不存在时什么也不做。 */
    public void persistState(TLRPC.Document document, int state) {
        if (document == null) {
            return;
        }
        final int dcId = document.dc_id;
        final long id = document.id;
        MessagesStorage.getInstance(currentAccount).getStorageQueue().postRunnable(() -> {
            try {
                SQLitePreparedStatement statement = MessagesStorage.getInstance(currentAccount).getDatabase()
                        .executeFast("UPDATE downloading_documents SET state = ?, date = ? WHERE hash = ? AND id = ?");
                statement.bindInteger(1, state);
                statement.bindLong(2, System.currentTimeMillis());
                statement.bindInteger(3, dcId);
                statement.bindLong(4, id);
                statement.step();
                statement.dispose();
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    /** 删除队列记录并删掉已落盘的本地文件（存储队列内一次完成，失败逐条忽略）。 */
    public void deleteRecords(ArrayList<MessageObject> messages) {
        if (messages == null || messages.isEmpty()) {
            return;
        }
        final ArrayList<MessageObject> toDelete = new ArrayList<>(messages);
        MessagesStorage.getInstance(currentAccount).getStorageQueue().postRunnable(() -> {
            try {
                SQLitePreparedStatement statement = MessagesStorage.getInstance(currentAccount).getDatabase()
                        .executeFast("DELETE FROM downloading_documents WHERE hash = ? AND id = ?");
                for (int i = 0; i < toDelete.size(); i++) {
                    MessageObject messageObject = toDelete.get(i);
                    if (messageObject.getDocument() == null) {
                        continue;
                    }
                    statement.requery();
                    statement.bindInteger(1, messageObject.getDocument().dc_id);
                    statement.bindLong(2, messageObject.getDocument().id);
                    statement.step();
                    try {
                        File file = FileLoader.getInstance(currentAccount).getPathToMessage(messageObject.messageOwner);
                        //noinspection ResultOfMethodCallIgnored
                        file.delete();
                    } catch (Exception e) {
                        FileLog.e(e);
                    }
                }
                statement.dispose();
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }
}
