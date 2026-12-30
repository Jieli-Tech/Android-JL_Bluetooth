package com.jieli.btsmart.demo.record;

import android.bluetooth.BluetoothDevice;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.file.op.ReadFileByClusterParam;
import com.jieli.bluetooth.bean.file.op.ReadFileParam;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.record.RecordFileOpImpl;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnTaskStateListener;
import com.jieli.bluetooth.utils.HealthUtil;
import com.jieli.filebrowse.bean.RegFile;
import com.jieli.filebrowse.bean.SDCardBean;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * RecordFileDemo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/10/28
 * note: AI录音文件示例
 * <p>录音文件可由设备触发产生，也可由音视频控制的录音功能触发产生。</p>
 */
public class RecordFileDemo {

    private static final int RECORD_TYPE_LIVE = 1; //现场录音
    private static final int RECORD_TYPE_CALL = 2; //通话录音
    /**
     * 解码后PCM体积上限: 4小时 * 16000 * 2 = 460800000字节
     */
    private static final long MAX_PCM_BYTES = 4L * 60 * 60 * 16000 * 2;
    /**
     * OPUS转PCM的体积估算比例
     */
    private static final int OPUS_TO_PCM_RATIO = 16;

    private RecordFileOpImpl recordFileOp;
    private BluetoothDevice device;


    public void init() {
        final com.jieli.bluetooth.impl.rcsp.RcspOpImpl rcspOp =
                RCSPController.getInstance().getRcspOp();
        device = rcspOp.getConnectedDevice();
        if (null == device) {
            System.out.println("[init] >>> Device is not connected.");
            return;
        }
        //单例方式(推荐)
        recordFileOp = RecordFileOpImpl.instance(rcspOp);
        //普通方式
        //recordFileOp = new RecordFileOpImpl(rcspOp);
    }

    /**
     * 查询设备端录音文件
     */
    public void queryRecordFiles() {
        if (null == recordFileOp || null == device) return;
        //1. 获取目标存储器，优先选择SD卡
        SDCardBean storage = getTargetStorage(device);
        if (null == storage) {
            System.out.println("[queryRecordFiles] >>> No available storage.");
            return;
        }
        //2. 设置录音文件夹
        recordFileOp.setRecordFolder(storage.getDevHandler(), new String[]{"JL_REC"});
        //3. 查询录音文件，L为现场录音，C为通话录音
        List<String> prefixes = Arrays.asList("L", "C");
        recordFileOp.queryRecordFileList(device, true, prefixes,
                new OnRcspActionCallback<List<RegFile>>() {
                    @Override
                    public void onSuccess(BluetoothDevice device, List<RegFile> files) {
                        //files --- 设备端录音文件列表
                        for (RegFile file : files) {
                            System.out.println("[queryRecordFiles] file : " + file.getName()
                                    + ", type : " + getRecordType(file.getName())
                                    + ", timestamp : " + getRecordTimestamp(file.getName())
                                    + ", cluster : " + file.getCluster());
                        }
                    }

                    @Override
                    public void onError(BluetoothDevice device, BaseError error) {
                        //查询失败，可能是录音文件夹不存在(设备还未录音)
                    }
                });
    }

    /**
     * 同步设备端新增录音文件(查询 -> 对比 -> 串行下载)
     *
     * @param localRecords 本地已有的录音记录
     * @param outputDir    下载输出目录
     */
    public void syncNewRecords(List<RecordKey> localRecords, File outputDir) {
        if (null == recordFileOp || null == device) return;
        SDCardBean storage = getTargetStorage(device);
        if (null == storage) return;
        recordFileOp.setRecordFolder(storage.getDevHandler(), new String[]{"JL_REC"});
        List<String> prefixes = Arrays.asList("L", "C");
        recordFileOp.queryRecordFileList(device, true, prefixes,
                new OnRcspActionCallback<List<RegFile>>() {
                    @Override
                    public void onSuccess(BluetoothDevice device, List<RegFile> deviceFiles) {
                        //找出新增文件
                        List<RegFile> newFiles = findNewFiles(deviceFiles, localRecords);
                        if (newFiles.isEmpty()) {
                            System.out.println("[syncNewRecords] >>> No new record file.");
                            return;
                        }
                        //串行下载新增文件
                        downloadRecordFiles(newFiles, outputDir);
                    }

                    @Override
                    public void onError(BluetoothDevice device, BaseError error) {
                        //查询失败
                    }
                });
    }

    /**
     * 下载单个录音文件
     */
    public void downloadRecordFile(RegFile regFile, File outputDir) {
        if (null == recordFileOp || null == device || null == regFile) return;
        SDCardBean storage = getTargetStorage(device);
        if (null == storage) return;
        String outputPath = new File(outputDir, regFile.getName()).getAbsolutePath();
        //按簇号下载，避免同名文件冲突
        ReadFileParam param = new ReadFileByClusterParam(device,
                storage.getDevHandler(), 0, regFile.getCluster(), outputPath);
        recordFileOp.downloadRecordFiles(device, param, new OnTaskStateListener() {
            @Override
            public void onStart() {
                //开始下载
            }

            @Override
            public void onProgress(int progress) {
                //下载进度(0~100)
            }

            @Override
            public void onStop() {
                //下载完成
                //TODO: 下载的是OPUS文件，需要解码为PCM，再封装为WAV
            }

            @Override
            public void onCancel(int reason) {
                //下载取消
            }

            @Override
            public void onError(int code, String message) {
                //下载失败
            }
        });
    }

    /**
     * 串行下载多个录音文件
     */
    public void downloadRecordFiles(List<RegFile> files, File outputDir) {
        if (null == recordFileOp || null == device || null == files || files.isEmpty()) return;
        SDCardBean storage = getTargetStorage(device);
        if (null == storage) return;
        downloadNext(storage, files, outputDir, 0);
    }

    /**
     * 查询本地已有的录音记录，用于对比新增文件
     * <p>
     * 实际项目中建议使用数据库保存录音记录，唯一键推荐: type_timestamp_cluster
     */
    public List<RegFile> findNewFiles(List<RegFile> deviceFiles, List<RecordKey> localRecords) {
        List<RegFile> newFiles = new ArrayList<>();
        if (null == deviceFiles || deviceFiles.isEmpty()) return newFiles;
        if (null == localRecords || localRecords.isEmpty()) return deviceFiles;
        Set<String> localKeys = new HashSet<>();
        for (RecordKey record : localRecords) {
            localKeys.add(record.getKey());
        }
        for (RegFile file : deviceFiles) {
            String fileName = file.getName();
            if (!fileName.endsWith(".ops")) continue;
            String key = getRecordType(fileName) + "_" + getRecordTimestamp(fileName)
                    + "_" + file.getCluster();
            if (!localKeys.contains(key)) {
                newFiles.add(file);
            }
        }
        return newFiles;
    }

    private void downloadNext(SDCardBean storage, List<RegFile> files, File outputDir, int index) {
        if (index >= files.size()) {
            System.out.println("[downloadRecordFiles] >>> All files downloaded.");
            return;
        }
        RegFile regFile = files.get(index);
        String outputPath = new File(outputDir, regFile.getName()).getAbsolutePath();
        ReadFileParam param = new ReadFileByClusterParam(device,
                storage.getDevHandler(), 0, regFile.getCluster(), outputPath);
        recordFileOp.downloadRecordFiles(device, param, new OnTaskStateListener() {
            @Override
            public void onStart() {
            }

            @Override
            public void onProgress(int progress) {
            }

            @Override
            public void onStop() {
                //解码前先做体积闸门，超长录音跳过并继续
                if (isOversize(new File(outputPath))) {
                    System.out.println("[downloadRecordFiles] >>> Skip oversize file : "
                            + regFile.getName());
                    downloadNext(storage, files, outputDir, index + 1);
                    return;
                }
                //TODO: 下载的是OPUS文件，需要解码为PCM，再流式封装为WAV
                //解码完成后还需要按实际PCM体积做第二次闸门
                downloadNext(storage, files, outputDir, index + 1);
            }

            @Override
            public void onCancel(int reason) {
            }

            @Override
            public void onError(int code, String message) {
                System.out.println("[downloadRecordFiles] >>> Failed : " + regFile.getName()
                        + ", code : " + code + ", message : " + message);
            }
        });
    }

    /**
     * 解码前估算PCM体积，避免超长录音解码时OOM
     */
    private boolean isOversize(File opusFile) {
        return null == opusFile || !opusFile.exists()
                || opusFile.length() * OPUS_TO_PCM_RATIO > MAX_PCM_BYTES;
    }

    private SDCardBean getTargetStorage(BluetoothDevice device) {
        if (null == recordFileOp) return null;
        List<SDCardBean> storages = recordFileOp.getOnlineStorages(device);
        if (null == storages || storages.isEmpty()) return null;
        SDCardBean target = storages.get(0);
        for (SDCardBean storage : storages) {
            if (storage.getIndex() == SDCardBean.INDEX_SD0
                    || storage.getIndex() == SDCardBean.INDEX_SD1) {
                target = storage;
                break;
            }
        }
        return target;
    }

    /**
     * 解析录音类型: L=现场录音, C=通话录音
     */
    private int getRecordType(String fileName) {
        if (null == fileName || fileName.isEmpty()) return -1;
        String prefix = fileName.substring(0, 1);
        if ("L".equalsIgnoreCase(prefix)) return RECORD_TYPE_LIVE;
        if ("C".equalsIgnoreCase(prefix)) return RECORD_TYPE_CALL;
        return -1;
    }

    /**
     * 解析录音时间戳
     * <p>文件名格式: [L|C][7位Base36时间戳].ops</p>
     */
    private long getRecordTimestamp(String fileName) {
        if (null == fileName || fileName.length() < 8) return -1;
        long value = decodeTimestamp36(fileName.substring(1, 8));
        if (value < 0) return -1;
        return HealthUtil.intToTime((int) value);
    }

    /**
     * 4字节协议时间 -> 7位Base36字符串
     */
    public static String encodeTimestamp36(long value) {
        if (value < 0 || value > 0xFFFFFFFFL) {
            throw new IllegalArgumentException("Invalid timestamp: " + value);
        }
        char[] chars = new char[7];
        long v = value;
        for (int i = 6; i >= 0; i--) {
            chars[i] = BASE36.charAt((int) (v % 36));
            v /= 36;
        }
        return new String(chars);
    }

    /**
     * 7位Base36字符串 -> 4字节协议时间
     * 非法字符、长度不为7或超出32位范围时返回-1
     */
    public static long decodeTimestamp36(String s) {
        if (null == s || s.length() != 7) return -1;
        long v = 0L;
        String upper = s.toUpperCase(Locale.US);
        for (int i = 0; i < upper.length(); i++) {
            int digit = BASE36.indexOf(upper.charAt(i));
            if (digit < 0) return -1;
            v = v * 36 + digit;
            if (v > 0xFFFFFFFFL) return -1;
        }
        return v;
    }

    private static final String BASE36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";


    /**
     * 录音记录唯一键
     */
    public static class RecordKey {
        private final int type;
        private final long timestamp;
        private final int cluster;

        public RecordKey(int type, long timestamp, int cluster) {
            this.type = type;
            this.timestamp = timestamp;
            this.cluster = cluster;
        }

        public String getKey() {
            return type + "_" + timestamp + "_" + cluster;
        }
    }
}
