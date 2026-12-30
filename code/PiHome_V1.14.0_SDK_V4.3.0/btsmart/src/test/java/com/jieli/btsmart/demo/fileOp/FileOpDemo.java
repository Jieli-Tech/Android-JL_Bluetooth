package com.jieli.btsmart.demo.fileOp;

import android.bluetooth.BluetoothDevice;

import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.file.op.CreateFileParam;
import com.jieli.bluetooth.bean.file.op.DeleteFileByClusterParam;
import com.jieli.bluetooth.bean.file.op.DeleteFileByNameParam;
import com.jieli.bluetooth.bean.file.op.ReadFileByClusterParam;
import com.jieli.bluetooth.bean.file.op.ReadFileByNameParam2;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.impl.rcsp.file.FileOpImpl;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnFlowStateCallback;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnTaskStateListener;
import com.jieli.filebrowse.bean.FileStruct;
import com.jieli.filebrowse.bean.Folder;
import com.jieli.filebrowse.bean.SDCardBean;
import com.jieli.filebrowse.interfaces.DeleteCallback;

import java.io.File;
import java.util.List;

/**
 * FileOpDemo
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 文件操作示范代码
 * @since 2024/6/21
 */
class FileOpDemo {

    /// 注意，以下示例代码，默认RCSP协议初始化已完成


    public void createBigFile(File file) {
        //Step1. 创建文件操作实现类
        FileOpImpl fileOp = FileOpImpl.instance(RCSPController.getInstance().getRcspOp());
        //Step2. 调用创建大文件的接口
        //file --- 文件
        final List<SDCardBean> onlineStorages = fileOp.getOnlineStorage();
        SDCardBean storage = null;
        if (null != onlineStorages) {
            for (SDCardBean sdCardBean : onlineStorages) {
                if (sdCardBean.isFlash() && sdCardBean.isOnline()) {
                    storage = sdCardBean;
                    break;
                }
            }
        }
        if (null == file || null == storage) return;
        CreateFileParam param = new CreateFileParam(RCSPController.getInstance().getUsingDevice(), file, storage);
        fileOp.createBigFile(param, new OnTaskStateListener() {
            @Override
            public void onStart() {
                //回调大文件传输开始
            }

            @Override
            public void onProgress(int progress) {
                //回调大文件传输进度
            }

            @Override
            public void onStop() {
                //回调大文件传输结束
            }

            @Override
            public void onCancel(int reason) {
                //回调大文件传输被中止
            }

            @Override
            public void onError(int code, String message) {
                //回调大文件传输异常
                //code --- 错误码
                //message --- 错误描述
            }
        });
    }


    public void cancelBigFileTransfer() {
        //Step1. 创建文件操作实现类
        FileOpImpl fileOp = FileOpImpl.instance(RCSPController.getInstance().getRcspOp());
        //Step2. 调用取消大文件传输的接口
        //只有在大文件传输中才会成功，可以用 fileOp.isFileOperating(); 来判断是否在文件操作
        fileOp.cancelBigFileTransfer(RCSPController.getInstance().getUsingDevice(), 0, new OnRcspActionCallback<Boolean>() {
            @Override
            public void onSuccess(BluetoothDevice device, Boolean message) {
                //回调操作成功 和 结果
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {
                //回调操作失败 和 错误信息
            }
        });
    }


    public void readFileByCluster() {
        //Step1. 创建文件操作实现类
        FileOpImpl fileOp = FileOpImpl.instance(RCSPController.getInstance().getRcspOp());
        final List<SDCardBean> onlineStorages = fileOp.getOnlineStorage();
        if (null == onlineStorages || onlineStorages.isEmpty()) return; //没有在线存储器
        SDCardBean storage = onlineStorages.get(0);
        final Folder folder = fileOp.getCurrentFolder(storage);
        /**
         * 通过{@link com.jieli.bluetooth.interfaces.rcsp.IFileOp#listFiles(BluetoothDevice, Folder, int, int, OnFlowStateCallback)} 获取文件列表
         */
        if (null == folder) return;
        List<FileStruct> files = folder.getChildFileStructs();
        FileStruct targetFile = null;
        for (FileStruct fileStruct : files) {
            if (fileStruct.isFile()) {
                targetFile = fileStruct;
                break;
            }
        }
        if (null == targetFile) return; //没有找到文件
        String output = "输出文件路径";
        //Step2. 创建读取文件参数
        ReadFileByClusterParam param = new ReadFileByClusterParam(RCSPController.getInstance().getUsingDevice(),
                storage.getDevHandler(), 0, targetFile.getCluster(), output);
        //Step3. 调用读取大文件的接口
        fileOp.readBigFile(param, new OnTaskStateListener() {
            @Override
            public void onStart() {
                //回调大文件传输开始
            }

            @Override
            public void onProgress(int progress) {
                //回调大文件传输进度
            }

            @Override
            public void onStop() {
                //回调大文件传输结束
            }

            @Override
            public void onCancel(int reason) {
                //回调大文件传输被中止
            }

            @Override
            public void onError(int code, String message) {
                //回调大文件传输异常
                //code --- 错误码
                //message --- 错误描述
            }
        });
    }

    public void readFileByName() {
        //Step1. 创建文件操作实现类
        FileOpImpl fileOp = FileOpImpl.instance(RCSPController.getInstance().getRcspOp());
        final List<SDCardBean> onlineStorages = fileOp.getOnlineStorage();
        if (null == onlineStorages || onlineStorages.isEmpty()) return; //没有在线存储器
        SDCardBean storage = onlineStorages.get(0);
        String fileName = "特定文件名"; //比如: CALL.TXT
        String output = "输出文件路径";
        //不推荐方式，需要固件端支持
        ReadFileByNameParam2 param = new ReadFileByNameParam2(RCSPController.getInstance().getUsingDevice(),
                storage.getDevHandler(), 0, fileName, output);
        //Step3. 调用读取大文件的接口
        fileOp.readBigFile(param, new OnTaskStateListener() {
            @Override
            public void onStart() {
                //回调大文件传输开始
            }

            @Override
            public void onProgress(int progress) {
                //回调大文件传输进度
            }

            @Override
            public void onStop() {
                //回调大文件传输结束
            }

            @Override
            public void onCancel(int reason) {
                //回调大文件传输被中止
            }

            @Override
            public void onError(int code, String message) {
                //回调大文件传输异常
                //code --- 错误码
                //message --- 错误描述
            }
        });
    }


    public void deleteFileByCluster() {
        //Step1. 创建文件操作实现类
        FileOpImpl fileOp = FileOpImpl.instance(RCSPController.getInstance().getRcspOp());
        final List<SDCardBean> onlineStorages = fileOp.getOnlineStorage();
        if (null == onlineStorages || onlineStorages.isEmpty()) return; //没有在线存储器
        SDCardBean storage = onlineStorages.get(0);
        final Folder folder = fileOp.getCurrentFolder(storage);
        /**
         * 通过{@link com.jieli.bluetooth.interfaces.rcsp.IFileOp#listFiles(BluetoothDevice, Folder, int, int, OnFlowStateCallback)} 获取文件列表
         */
        if (null == folder) return;
        List<FileStruct> files = folder.getChildFileStructs();
        FileStruct targetFile = null;
        for (FileStruct fileStruct : files) {
            if (fileStruct.isFile()) {
                targetFile = fileStruct;
                break;
            }
        }
        if (null == targetFile) return; //没有找到文件
        //Step2. 创建删除文件参数
        DeleteFileByClusterParam param = new DeleteFileByClusterParam(RCSPController.getInstance().getUsingDevice(), targetFile);
        //Step3. 调用删除文件的接口
        fileOp.deleteFile(param, new DeleteCallback() {
            @Override
            public void onSuccess(FileStruct fileStruct) {
                //回调删除文件成功
                //fileStruct --- 删除成功的文件
            }

            @Override
            public void onError(int code, FileStruct fileStruct) {
                //回调删除文件失败
                //code --- 错误码
                //fileStruct --- 删除失败的文件
            }

            @Override
            public void onFinish() {
                //回调删除文件流程结束
            }
        });
    }

    public void deleteFileByName() {
        //Step1. 创建文件操作实现类
        FileOpImpl fileOp = FileOpImpl.instance(RCSPController.getInstance().getRcspOp());
        String fileName = "特定文件名";
        //Step2. 创建删除文件参数
        DeleteFileByNameParam param = new DeleteFileByNameParam(RCSPController.getInstance().getUsingDevice(), fileName);
        //Step3. 调用删除文件的接口
        fileOp.deleteFile(param, new DeleteCallback() {
            @Override
            public void onSuccess(FileStruct fileStruct) {
                //回调删除文件成功
                //fileStruct --- 删除成功的文件
            }

            @Override
            public void onError(int code, FileStruct fileStruct) {
                //回调删除文件失败
                //code --- 错误码
                //fileStruct --- 删除失败的文件
            }

            @Override
            public void onFinish() {
                //回调删除文件流程结束
            }
        });
    }

}
