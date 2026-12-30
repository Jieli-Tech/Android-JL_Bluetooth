package com.jieli.bt.sdk.tool.translation

import android.content.res.Resources.NotFoundException
import androidx.core.util.Consumer
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CHexConver
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.ui.function.tanslation.TranslationViewModel
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.bt.sdk.util.WavKit
import com.jieli.jl_audio_decode.callback.OnDecodeStreamCallback
import com.jieli.jl_audio_decode.exceptions.OpusException
import com.jieli.jl_audio_decode.opus.OpusManager
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * @author zqjasonzhong
 * @since 2025/1/4
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 录音文件辅助类
 */
class RecordFileHelper {

    companion object {

        /**
         * 有效录音文件的最小PCM长度(字节)
         *
         * 空文件转wav只会得到一个44字节、没有音频内容的文件，
         * 需要在封装前拦掉，避免用户拿到打不开的录音
         */
        private const val MIN_PCM_FILE_SIZE = 1024L
    }

    /**
     * 当前录音文件路径
     *
     * 退出录音模式时需要把路径打出来，方便定位保存下来的录音文件
     */
    val currentFilePath: String?
        get() = filePath

    private val tag = RecordFileHelper::class.java.simpleName

    /**
     * OPUS解码器
     */
    private var opusDecoder: OpusManager? = null

    /**
     * 文件输出流
     */
    private var fileOutput: FileOutputStream? = null

    /**
     * 输出文件路径
     */
    private var filePath: String? = null

    /**
     * 保存结果回调
     *
     * 解码器已经自行结束时，[stop] 仍需要把文件收尾保存并通知上层，
     * 所以回调要留存一份，不能只放在匿名解码回调的捕获变量里
     */
    private var resultCallback: Consumer<StateResult<String>>? = null

    /**
     * 是否正在释放解码器
     *
     * OpusManager.release() 会同步回调 onComplete/onError，而文件收尾此时已由
     * [closeFileStream] 负责；忽略这次回调，避免同一次停止被当成两次结束，
     * 把本该丢弃的文件按成功保存。
     */
    @Volatile
    private var isReleasingDecoder = false

    /**
     * 开启录音文件数据保存
     */
    fun start(filePath: String, callback: Consumer<StateResult<String>>?) {
        closeFileStream(false, callback)
        resultCallback = callback
        if (null == opusDecoder) {
            try {
                opusDecoder = OpusManager()
            } catch (e: OpusException) {
                JL_Log.w(tag, "start", "Failed to init opus manager. $e")
                callback?.accept(
                    StateResult(
                        TranslationViewModel.OP_RECORD_FILE,
                        StateResult.STATE_FINISH,
                        ErrorCode.SUB_ERR_OP_FAILED,
                        "Failed to init opus manager. ${e.message}",
                        filePath
                    )
                )
                return
            }
        }
        opusDecoder?.let { opus ->
            if (!openFileStream(filePath, callback)) return
            opus.startDecodeStream(object : OnDecodeStreamCallback {
                override fun onStart() {
                    JL_Log.d(tag, "onStart", "opus decode.")
                }

                override fun onComplete(path: String?) {
                    if (isReleasingDecoder) {
                        JL_Log.d(tag, "onComplete", "Decoder is releasing, ignore the callback.")
                        return
                    }
                    JL_Log.i(tag, "onComplete", "path : $path")
                    closeFileStream(true, callback)
                }

                override fun onError(code: Int, message: String?) {
                    if (isReleasingDecoder) {
                        JL_Log.d(
                            tag, "onError",
                            "Decoder is releasing, ignore the callback. code : $code, message : $message"
                        )
                        return
                    }
                    JL_Log.w(tag, "onError", "code : $code, message : $message")
                    closeFileStream(false, callback)
                    callback?.accept(
                        StateResult(
                            TranslationViewModel.OP_RECORD_FILE,
                            StateResult.STATE_FINISH,
                            code,
                            message ?: "", filePath
                        )
                    )
                }

                override fun onDecodeStream(data: ByteArray?) {
                    JL_Log.d(tag, "onDecodeStream", "data size : ${data?.size ?: 0}")
                    data?.let { writeFileData(it) }
                }
            })
        }
    }

    /**
     * 停止录音文件保存
     */
    fun stop(): Boolean {
        val opus = opusDecoder ?: return false
        if (opus.isDecodeStream) {
            opus.stopDecodeStream()
        } else {
            // 解码器可能已经先结束(设备停止上报或者被上层释放)，此时文件里已经有音频，
            // 必须按"保存"收尾；按"丢弃"处理会直接删掉整段录音
            JL_Log.d(tag, "stop", "Decoder already finished, save the record file. path : $filePath")
            closeFileStream(true, resultCallback)
        }
        return true
    }

    fun writeAudioData(data: ByteArray): Boolean {
        opusDecoder?.let { opus ->
            if (opus.isDecodeStream) {
                opus.writeAudioStream(data)
                return true
            }
        }
        return false
    }

    private fun stopOpusDecode() {
        val opus = opusDecoder ?: return
        //先摘掉引用，释放期间即使回调重入，也不会再次走到这里
        opusDecoder = null
        try {
            if (opus.isDecodeStream) {
                opus.stopDecodeStream()
            }
        } catch (e: Exception) {
            JL_Log.w(tag, "stopOpusDecode", "Failed to stop decode stream. error : $e")
        }
        isReleasingDecoder = true
        try {
            opus.release()
        } catch (e: Exception) {
            JL_Log.w(tag, "stopOpusDecode", "Failed to release decoder. error : $e")
        } finally {
            isReleasingDecoder = false
        }
    }

    private fun openFileStream(
        filePath: String,
        callback: Consumer<StateResult<String>>?
    ): Boolean {
        if (null == fileOutput) {
            try {
                fileOutput = FileOutputStream(filePath)
                this.filePath = filePath
                JL_Log.d(tag, "open file successfully. path : $filePath")
                callback?.accept(
                    StateResult(
                        TranslationViewModel.OP_RECORD_FILE,
                        StateResult.STATE_WORKING, ErrorCode.ERR_NONE, data = filePath
                    )
                )
                return true
            } catch (e: Exception) {
                JL_Log.w(
                    tag, "openFileStream", "Not found file. " +
                            "path :$filePath, " +
                            "\n error : $e"
                )
                callback?.accept(
                    StateResult(
                        TranslationViewModel.OP_RECORD_FILE,
                        StateResult.STATE_FINISH,
                        ErrorCode.SUB_ERR_IO_EXCEPTION,
                        "Not found file. " +
                                "path :$filePath, " +
                                "\n error : $e",
                        filePath
                    )
                )
                return false
            }
        }
        return true
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun closeFileStream(
        isSaveFile: Boolean,
        callback: Consumer<StateResult<String>>?
    ) {
        //收尾分支必须留痕：之前出现过解码器先结束、停止时走丢弃分支把录音删掉且没有任何日志的情况
        JL_Log.d(
            tag, "closeFileStream", "isSaveFile : $isSaveFile, path : $filePath" +
                    ", exists : ${filePath?.let { File(it).exists() }}" +
                    ", size : ${filePath?.let { File(it).length() }}"
        )
        stopOpusDecode()
        try {
            fileOutput?.close()
        } catch (e: IOException) {
            JL_Log.w(
                tag, "closeFileStream", "Failed to close file. " +
                        "path :$filePath, " +
                        "\n error : $e"
            )
        }
        filePath?.let { path ->
            val pcmFile = File(path)
            if (!pcmFile.exists()) return
            if (!isSaveFile) {
                pcmFile.delete()
                return
            }
            //没有收到音频时文件只有0字节，不能当成有效录音
            if (pcmFile.length() < MIN_PCM_FILE_SIZE) {
                JL_Log.w(
                    tag, "closeFileStream", "Record file has no audio data, delete it. " +
                            "path :$path, size : ${pcmFile.length()}"
                )
                pcmFile.delete()
                callback?.accept(
                    StateResult(
                        TranslationViewModel.OP_RECORD_FILE,
                        StateResult.STATE_FINISH,
                        ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                        "Record file has no audio data.",
                        path
                    )
                )
                return
            }
            GlobalScope.launch(Dispatchers.IO) {
                var filePath = path
                val wavFilePath = path.replace(".pcm", ".wav")
                if (WavKit.pcmToWav(path, wavFilePath)) {
                    FileUtil.deleteFile(pcmFile)
                    filePath = wavFilePath
                }
                callback?.accept(
                    StateResult(
                        TranslationViewModel.OP_RECORD_FILE,
                        StateResult.STATE_FINISH,
                        ErrorCode.ERR_NONE,
                        "",
                        filePath
                    )
                )
            }
        }
        filePath = null
        fileOutput = null
    }

    private fun writeFileData(data: ByteArray): Boolean {
        fileOutput?.let { output ->
            try {
                output.write(data)
                return true
            } catch (e: IOException) {
                JL_Log.w(
                    tag, "writeFileData", "Failed to write data. " +
                            "\n data :${CHexConver.byte2HexStr(data)}, " +
                            "\n error : $e"
                )
            }
        }
        return false
    }
}