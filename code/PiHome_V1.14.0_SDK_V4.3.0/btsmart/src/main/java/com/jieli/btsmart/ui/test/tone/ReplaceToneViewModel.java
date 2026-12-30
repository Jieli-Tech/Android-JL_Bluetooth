package com.jieli.btsmart.ui.test.tone;

import android.bluetooth.BluetoothDevice;
import android.content.Context;

import androidx.lifecycle.MutableLiveData;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.tone.ToneBlockInfo;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.impl.rcsp.tone.ReplaceToneOpImpl;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.tone.OnToneStateCallback;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.btsmart.MainApplication;
import com.jieli.btsmart.R;
import com.jieli.btsmart.constant.SConstant;
import com.jieli.btsmart.data.model.basic.OpResult;
import com.jieli.btsmart.data.model.basic.StateResult;
import com.jieli.btsmart.tool.configure.ConfigureKit;
import com.jieli.btsmart.util.AppUtil;
import com.jieli.btsmart.viewmodel.base.BtBasicVM;
import com.jieli.component.utils.FileUtil;
import com.jieli.filebrowse.bean.SDCardBean;
import com.jieli.lib.pack.PackResFormat;
import com.jieli.lib.pack.model.ResourceInfo;
import com.jieli.lib.pack.model.ResourceInfoList;
import com.jieli.lib.wts.WtsEncode;
import com.jieli.lib.wts.model.EncodeParam;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ReplaceToneViewModel
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 替换提示音文件逻辑实现
 * @since 2024/1/25
 */
public class ReplaceToneViewModel extends BtBasicVM {
    /**
     * 替换文件功能实现
     */
    private final ReplaceToneOpImpl mReplaceToneOp;
    /**
     * 打包算法操作类
     */
    private final PackResFormat mPackResFormat;
    /**
     * WTS转码操作类
     */
    private final WtsEncode mWtsEncode;
    /**
     * 操作线程
     */
    private final ExecutorService mThreadTool = Executors.newSingleThreadExecutor();

    /**
     * 初始化结果回调
     */
    public final MutableLiveData<OpResult<Boolean>> initMLD = new MutableLiveData<>();
    /**
     * 同步资源结果回调
     */
    public final MutableLiveData<StateResult<Boolean>> syncResMLD = new MutableLiveData<>();
    /**
     * 读取提示音区域信息回调
     */
    public final MutableLiveData<OpResult<ToneBlockInfo>> toneBlockInfoMLD = new MutableLiveData<>();
    /**
     * 替换文件结果回调
     */
    public final MutableLiveData<StateResult<Boolean>> replaceStateMLD = new MutableLiveData<>();

    public ReplaceToneViewModel() {
        mReplaceToneOp = ReplaceToneOpImpl.instance(mRCSPController.getRcspOp());
        mPackResFormat = new PackResFormat();
        mWtsEncode = WtsEncode.getInstance();

        int code = mReplaceToneOp.isSupportReplaceTone() ? ErrorCode.ERR_NONE : ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION;
        initMLD.postValue(new OpResult<Boolean>()
                .setCode(code)
                .setData(code == ErrorCode.ERR_NONE)
                .setMessage(ErrorCode.code2Msg(code)));
    }

    public boolean isReplacing() {
        return mReplaceToneOp.isReplacing();
    }

    public void syncResource(Context context) {
        if (syncResMLD.getValue() != null && syncResMLD.getValue().getState() == StateResult.STATE_WORKING) {
            return;
        }
        if (!ConfigureKit.getInstance().isNeedUpdateToneFile(context)) {

            return;
        }
        syncResMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_WORKING).setCode(0));
        asyncRun(() -> {
            String[] dirArray = new String[]{SConstant.DIR_TONE};
            for (String dirName : dirArray) {
                File dirFile = new File(FileUtil.createFilePath(context, dirName));
                if (dirFile.exists()) {
                    FileUtil.deleteFile(dirFile);
                }
                AppUtil.copyAssets(context, dirName, dirFile.getPath());
            }
            ConfigureKit.getInstance().updateUpdateToneFileVersion(context);
            syncResMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_FINISH).setCode(0).setData(true));
        });
    }

    public ToneBlockInfo getToneBlockInfo() {
        OpResult<ToneBlockInfo> result = toneBlockInfoMLD.getValue();
        if (null == result || !result.isSuccess()) return null;
        return result.getData();
    }

    public void readToneBlockInfo() {
        mReplaceToneOp.requestToneBlockInfo(new OnRcspActionCallback<ToneBlockInfo>() {
            @Override
            public void onSuccess(BluetoothDevice device, ToneBlockInfo message) {
                toneBlockInfoMLD.postValue(new OpResult<ToneBlockInfo>()
                        .setCode(0)
                        .setData(message));
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                toneBlockInfoMLD.postValue(new OpResult<ToneBlockInfo>()
                        .setCode(error.getSubCode())
                        .setMessage(error.getMessage()));
            }
        });
    }

    public void replaceToneFile(List<ToneFile> files, boolean isBold) {
        if (replaceStateMLD.getValue() != null && replaceStateMLD.getValue().getState() == StateResult.STATE_WORKING) {
            return;
        }
        replaceStateMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_WORKING).setCode(0));
        fileToWts(files, isBold);
    }

    @Override
    protected void release() {
        if (!mThreadTool.isShutdown()) {
            mThreadTool.shutdownNow();
        }
        mPackResFormat.destroy();
        mReplaceToneOp.destroy();
        super.release();
    }

    private void asyncRun(Runnable runnable) {
        if (null == runnable || mThreadTool.isShutdown()) return;
        mThreadTool.submit(runnable);
    }

    //文件转码
    private void fileToWts(List<ToneFile> files, boolean isBold) {
        asyncRun(() -> {
            final String dirPath = FileUtil.createFilePath(MainApplication.getApplication(), SConstant.DIR_TONE, SConstant.DIR_WTS);
            for (ToneFile file : files) {
                String outFilePath = dirPath + File.separator + AppUtil.getNameNoSuffix(file.getName()) + ".wts";
                int ret = mWtsEncode.pcmToWts(new EncodeParam(file.getFile().getPath(), outFilePath));
                if (ret < 0) {
                    replaceStateMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_FINISH)
                            .setCode(ret).setMessage(CommonUtil.formatString("WTS transcoding failed. File name: %s.", file.getName())));
                    return;
                }
                file.setWtsFile(new File(outFilePath));
            }
            final ToneBlockInfo blockInfo = getToneBlockInfo();
            if (null == blockInfo) {
                replaceStateMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_FINISH)
                        .setCode(ErrorCode.SUB_ERR_PARAMETER).setMessage(MainApplication.getApplication().getString(R.string.missing_block_info)));
                return;
            }
            String packetFilePath = packWtsFiles(files, blockInfo);
            File packetFile = new File(packetFilePath);
            if (!packetFile.exists() || !packetFile.isFile()) {
                return;
            }
            replaceTone(packetFile, isBold);
        });
    }

    //文件打包
    private String packWtsFiles(List<ToneFile> files, ToneBlockInfo blockInfo) {
        List<ResourceInfo> resourceInfos = new ArrayList<>();
        for (ToneFile tone : files) {
            File wtsFile = tone.getWtsFile();
            byte[] data = readDataByFile(wtsFile);
            resourceInfos.add(new ResourceInfo(wtsFile.getName(), tone.getNickname(), wtsFile.getPath(), data));
        }
        ResourceInfoList resourceInfoList = new ResourceInfoList();
        resourceInfoList.setList(resourceInfos);
        String packetName = blockInfo.getFileName();
        byte[] packetData = mPackResFormat.packResource(resourceInfoList, packetName);
        if (packetData == null || packetData.length == 0) {
            replaceStateMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_FINISH)
                    .setCode(ErrorCode.SUB_ERR_PARSE_DATA).setMessage(CommonUtil.formatString("Packaging failed. Package name: %s.", packetName)));
            return "";
        }
        final String dirPath = FileUtil.createFilePath(MainApplication.getApplication(), SConstant.DIR_TONE, SConstant.DIR_OUTPUT);
        String outputFilePath = dirPath + File.separator + "tone.cfg";
        File outputFile = new File(outputFilePath);
        if (outputFile.exists() && outputFile.isFile()) {
            outputFile.delete();
        }
        if (FileUtil.bytesToFile(packetData, outputFilePath)) {
            return outputFilePath;
        } else {
            replaceStateMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_FINISH)
                    .setCode(ErrorCode.SUB_ERR_PARSE_DATA).setMessage(CommonUtil.formatString(
                            "Failed to save package file. Output File Path: %s.", outputFilePath)));
            return "";
        }
    }

    //替换文件
    public void replaceTone(File file, boolean isBold) {
        mReplaceToneOp.replaceToneFile(file, new SDCardBean().setDevHandler(-1).setOnline(true), isBold, new OnToneStateCallback() {
            @Override
            public void onStart(String filePath) {

            }

            @Override
            public void onProgress(int progress) {
                replaceStateMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_WORKING).setCode(0)
                        .setProgress(progress));
            }

            @Override
            public void onStop() {
                replaceStateMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_FINISH).setCode(0).setData(true));
            }

            @Override
            public void onError(BaseError error) {
                replaceStateMLD.postValue(new StateResult<Boolean>().setState(StateResult.STATE_FINISH)
                        .setCode(error.getSubCode()).setMessage(error.getMessage()));
            }
        });
    }

    private byte[] readDataByFile(File file) {
        try {
            FileInputStream inputStream = new FileInputStream(file);
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            int readSize;
            byte[] buffer = new byte[1024];
            while ((readSize = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, readSize);
            }
            byte[] data = outputStream.toByteArray();
            inputStream.close();
            outputStream.close();
            return data;
        } catch (IOException e) {
            e.printStackTrace();
        }
        return new byte[0];
    }
}