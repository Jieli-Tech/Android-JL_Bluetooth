package com.jieli.btsmart.ui.translate;

import android.bluetooth.BluetoothDevice;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.MainApplication;
import com.jieli.btsmart.constant.SConstant;
import com.jieli.btsmart.data.model.basic.OpResult;
import com.jieli.btsmart.data.model.basic.StateResult;
import com.jieli.btsmart.data.model.translation.TranslationRecord;
import com.jieli.btsmart.data.model.translation.TranslationSessionRecord;
import com.jieli.btsmart.tool.ai.doubao.tts.LazySourceTtsSynthesizer;
import com.jieli.btsmart.tool.room.repository.TranslationRepository;
import com.jieli.btsmart.tool.translate.player.AudioPlayer;
import com.jieli.btsmart.tool.translate.player.OnPlayerStateCallback;
import com.jieli.btsmart.tool.translate.player.TranslationSessionPlayer;
import com.jieli.btsmart.util.TranslateUtil;
import com.jieli.btsmart.util.WavUtil;
import com.jieli.btsmart.viewmodel.base.BtBasicVM;
import com.jieli.component.utils.FileUtil;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * SessionRecordViewModel
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 会议记录逻辑实现
 * @since 2025/8/26
 */
public class SessionRecordViewModel extends BtBasicVM {

    private final BluetoothDevice device;
    private final int sessionId;
    private final TranslationSessionPlayer mPlayer;
    /**
     * 是否已发起原文TTS懒合成
     */
    private boolean sourceTtsRequested;
    /**
     * 是否已释放(页面退出后懒合成回调仍可能到达)
     */
    private volatile boolean released;

    public final MutableLiveData<TranslationSessionRecord> sessionRecordMLD = new MutableLiveData<>();
    public final MutableLiveData<Integer> playerStateMLD = new MutableLiveData<>();
    public final MutableLiveData<StateResult<Integer>> stateMLD = new MutableLiveData<>();
    public final MutableLiveData<OpResult<TranslationRecord>> recordStateMLD = new MutableLiveData<>();


    /**
     * 播放器状态回调
     * <p>
     * 构造阶段注册; 成员化是为了释放时按回调所有权判断, 避免旧页面误释放新页面刚接管的播放器。
     * </p>
     */
    private final OnPlayerStateCallback mPlayerStateCallback = new OnPlayerStateCallback() {
        @Override
        public void onSessionRecordChange(@NonNull TranslationSessionRecord record) {
            //先迁移旧路径, 再通知界面, 避免自动播放拿到带 ':' 的旧路径
            final boolean firstLoad = !sourceTtsRequested;
            if (firstLoad) {
                sourceTtsRequested = true;
                migrateLegacyAudioPaths(record);
            }
            sessionRecordMLD.postValue(record);
            //打开记录页时懒合成缺失的原文WAV, 不阻塞译文播放
            if (firstLoad) {
                lazySynthesizeSourceWav(record);
            }
        }

        @Override
        public void onStart() {
            stateMLD.postValue(new StateResult<Integer>()
                    .setState(StateResult.STATE_WORKING).setProgress(-1)
                    .setCode(OpResult.RES_SUCCESS));
        }

        @Override
        public void onStateChange(int state) {
            if (state != AudioPlayer.STATE_IDLE) {
                postPlayerState(state);
            }
        }

        @Override
        public void onProgress(int progress) {
            stateMLD.setValue(new StateResult<Integer>()
                    .setState(StateResult.STATE_WORKING).setProgress(progress)
                    .setCode(OpResult.RES_SUCCESS));
        }

        @Override
        public void onTranslationRecord(int index, @NonNull TranslationRecord record) {
            recordStateMLD.postValue(new OpResult<TranslationRecord>(index)
                    .setCode(OpResult.RES_SUCCESS)
                    .setData(record));
        }

        @Override
        public void onError(int index, int type, int code, String message) {
            recordStateMLD.postValue(new OpResult<TranslationRecord>(index)
                    .setCode(code)
                    .setMessage(message));
        }

        @Override
        public void onStop(int result) {
            postPlayerState(AudioPlayer.STATE_IDLE);
            stateMLD.setValue(new StateResult<Integer>()
                    .setState(StateResult.STATE_FINISH)
                    .setCode(result)
                    .setMessage(ErrorCode.code2Msg(result)));
        }
    };

    public SessionRecordViewModel(BluetoothDevice device, int sessionId) {
        this.device = device;
        this.sessionId = sessionId;
        mPlayer = TranslationSessionPlayer.getInstance();
        mPlayer.setOnPlayerStateCallback(mPlayerStateCallback);
        //复用到的实例可能还在播上一条记录页的音频: 必须先停掉, 否则旧音频会继续播放并把
        //进度/选中记录回调到本页, 本页首次渲染也会被 isPlayerActive() 挡住(内容不刷新)
        mPlayer.stop(false);
        mPlayer.updateTranslationSessionRecord(sessionId);
    }

    public boolean isPlaying() {
        return mPlayer.isPlaying();
    }

    public boolean isPaused() {
        return mPlayer.isPaused();
    }

    public int getCurrentPosition() {
        return mPlayer.getCurrentPosition();
    }

    public BluetoothDevice getDevice() {
        return device;
    }

    public TranslationSessionRecord getSessionRecord() {
        return sessionRecordMLD.getValue();
    }

    public TranslationRecord getRecordByPosition(int position) {
        final TranslationSessionRecord sessionRecord = getSessionRecord();
        if (null == sessionRecord) return null;
        return sessionRecord.getItem(position);
    }

    public boolean play(int type) {
        return mPlayer.autoPlay(type);
    }

    public boolean playByPosition(int type, int position) {
        return mPlayer.play(type, position);
    }

    public boolean playByProgress(int type, int progress) {
        return mPlayer.playByProgress(type, progress);
    }

    public boolean pause() {
        return mPlayer.pause();
    }

    public boolean resume() {
        return mPlayer.resume();
    }

    @Override
    protected void release() {
        released = true;
        //只能释放仍由自己持有回调的实例: 快速返回再点另一条记录时, 新页面会先接管同一个
        //播放器, 旧页面Activity晚一步才销毁; 这里无条件清回调和释放会让新页面收不到任何
        //数据(白屏)。判据与反例见TranslationSessionPlayer.release(owner)
        mPlayer.release(mPlayerStateCallback);
        super.release();
    }

    /**
     * 懒合成记录中缺失的原文WAV
     * <p>
     * 翻译时不再同步合成原文音频; 打开记录页后按需逐条生成,
     * 生成完成后刷新播放器数据(时长/文件路径)。
     * </p>
     */
    private void lazySynthesizeSourceWav(@NonNull TranslationSessionRecord record) {
        LazySourceTtsSynthesizer.getInstance().resetFailedRecords();
        for (TranslationRecord item : record.getRecords()) {
            if (TextUtils.isEmpty(item.getSrcFilePath()) && !TextUtils.isEmpty(item.getSrcText())) {
                LazySourceTtsSynthesizer.getInstance().synthesize(item, (success, filePath) -> {
                    if (released || !success) return;
                    //合成器更新的是首次打开记录页时传入的记录对象, 退出再进入后本页拿到的是新查询的对象;
                    //这里用回调返回的文件路径补齐本页记录, 否则时长/路径不会更新(表现为合成没继续)
                    if (!TextUtils.isEmpty(filePath) && TextUtils.isEmpty(item.getSrcFilePath())) {
                        item.setSrcFilePath(filePath);
                        item.setSrcFileDuration(WavUtil.getWavDuration(filePath));
                    }
                    //合成完成后记录时长有变化, 必须刷新界面总时长, 否则播放进度会超过结束时长;
                    //播放/暂停中由记录页只更新时长, 不重置进度和列表
                    sessionRecordMLD.postValue(record);
                });
            }
        }
    }

    /**
     * 迁移旧版本生成的音频路径
     * <p>
     * 旧版本直接用 MAC 地址(E4:82:58:FA:1C:98)做目录名, 带 ':' 的路径
     * Android 播放器无法播放; 打开记录页时把文件搬到去掉分隔符的新目录并更新数据库。
     * </p>
     */
    private void migrateLegacyAudioPaths(@NonNull TranslationSessionRecord record) {
        for (TranslationRecord item : record.getRecords()) {
            boolean changed = false;
            final String srcPath = item.getSrcFilePath();
            final String newSrcPath = migrateLegacyAudioPath(item.getMac(), srcPath);
            if (!TextUtils.equals(srcPath, newSrcPath)) {
                item.setSrcFilePath(newSrcPath);
                changed = true;
            }
            final String destPath = item.getDestFilePath();
            final String newDestPath = migrateLegacyAudioPath(item.getMac(), destPath);
            if (!TextUtils.equals(destPath, newDestPath)) {
                item.setDestFilePath(newDestPath);
                changed = true;
            }
            if (changed) {
                TranslationRepository.getInstance().updateTranslationRecord(item, null);
            }
        }
    }

    private String migrateLegacyAudioPath(String mac, String path) {
        if (TextUtils.isEmpty(path) || !path.contains(":")) return path;
        final int index = path.lastIndexOf('/');
        if (index < 0 || index >= path.length() - 1) return path;
        final String fileName = path.substring(index + 1);
        final String dir = FileUtil.createFilePath(MainApplication.getApplication(),
                SConstant.DIR_TRANSLATION, TranslateUtil.formatDeviceAddress(mac));
        if (TextUtils.isEmpty(dir)) return path;
        final String newPath = dir + File.separator + fileName;
        final File oldFile = new File(path);
        final File newFile = new File(newPath);
        if (!newFile.exists() && oldFile.exists()) {
            if (!oldFile.renameTo(newFile)) {
                copyFile(oldFile, newFile);
                if (newFile.exists()) {
                    oldFile.delete();
                }
            }
        }
        if (newFile.exists()) {
            JL_Log.d("SessionRecordViewModel", "migrateLegacyAudioPath",
                    "old : " + path + ", new : " + newPath);
            return newPath;
        }
        return path;
    }

    private void copyFile(File src, File dest) {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = in.read(buffer)) > 0) {
                out.write(buffer, 0, length);
            }
        } catch (Exception e) {
            JL_Log.w("SessionRecordViewModel", "copyFile", "Exception : " + e.getMessage());
        }
    }

    private void postPlayerState(int state){
        Integer cacheState = playerStateMLD.getValue();
        if (cacheState == null || cacheState != state) {
            playerStateMLD.postValue(state);
        }
    }

    public static class Factory implements ViewModelProvider.Factory {

        private final BluetoothDevice device;
        private final int sessionId;

        public Factory(BluetoothDevice device, int sessionId) {
            this.device = device;
            this.sessionId = sessionId;
        }

        @NonNull
        @Override
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            return (T) new SessionRecordViewModel(device, sessionId);
        }
    }

}
