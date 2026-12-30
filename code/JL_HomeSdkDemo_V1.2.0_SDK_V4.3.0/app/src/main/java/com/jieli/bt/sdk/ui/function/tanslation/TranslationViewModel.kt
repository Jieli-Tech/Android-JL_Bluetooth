package com.jieli.bt.sdk.ui.function.tanslation

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.configuration.TwsHeadsetConfiguration
import com.jieli.bluetooth.bean.device.voice.VolumeInfo
import com.jieli.bluetooth.bean.record.RecordParam
import com.jieli.bluetooth.bean.record.RecordState
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.RoleInfo
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.bean.translation.TranslationOption
import com.jieli.bluetooth.bean.translation.TwsStatus
import com.jieli.bluetooth.constant.AttrAndFunCode
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.impl.rcsp.record.RecordOpImpl
import com.jieli.bluetooth.impl.rcsp.translation.TranslationImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.interfaces.rcsp.record.OnRecordStateCallback
import com.jieli.bluetooth.interfaces.rcsp.translation.TranslationCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.result.OpResult
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.tool.configure.ConfigurationKit
import com.jieli.bt.sdk.tool.translation.AITranslationImpl
import com.jieli.bt.sdk.tool.translation.OnLogListener
import com.jieli.bt.sdk.tool.translation.RecordFileHelper
import com.jieli.bt.sdk.tool.translation.TranslationAudioSaver
import com.jieli.bt.sdk.ui.base.BluetoothViewModel
import com.jieli.bt.sdk.util.FileUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * @author zqjasonZhong
 * @since 2025/1/1
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译功能逻辑实现
 */
class TranslationViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    companion object {

        const val OP_ENTER_MODE = 0x20
        const val OP_EXIT_MODE = 0x21
        const val OP_READ_MODE = 0x22
        const val OP_SYNC_TRANSLATION_MODE = 0x23

        const val OP_RECORD_FILE = 0x24

        val timeFormat = SimpleDateFormat("yyyy/MM/dd HH:mm:ss.SSS", Locale.ENGLISH)

        /**
         * 手机媒体音量在Settings中的key
         */
        private const val KEY_VOLUME_MUSIC = "volume_music"

        /**
         * 系统媒体音量变化广播
         *
         * AudioManager.VOLUME_CHANGED_ACTION 是隐藏常量，这里使用其实际值。
         */
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

        /**
         * 系统音量变化广播中的流类型 extra
         *
         * AudioManager.EXTRA_VOLUME_STREAM_TYPE 是隐藏常量，这里使用其实际值。
         */
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"

        /**
         * 设备音量回报的抑制时间
         *
         * App 下发音量后设备会回报一次；手机音量连续调节时回报会滞后，
         * 需要在该窗口内忽略，避免左右耳用旧音量互相覆盖。
         */
        private const val VOLUME_ECHO_SUPPRESS_MS = 1000L

        /**
         * 无效的录音源
         */
        private const val INVALID_AUDIO_SOURCE = -1
    }

    /**
     * 配置工具类
     */
    private val configurationKit = ConfigurationKit.getInstance()

    /**
     * 初始化结果回调
     */
    val initMLD = MutableLiveData<Boolean>()

    /**
     * 模式切换回调
     */
    val modeChangeMLD = MutableLiveData<TranslationMode>()

    /**
     * 打印日志回调
     */
    val logMLD = MutableLiveData<String>()

    /**
     * 翻译文本结果回调
     *
     * 用于界面展示识别文本、译文、音频来源与格式。
     */
    val translationTextMLD = MutableLiveData<AITranslationImpl.TranslationTextResult>()

    /**
     * 录音文件助手
     */
    private var recordFileHelper: RecordFileHelper? = null

    /**
     * 翻译上下行原始音频保存器
     *
     * 与ViewModel同生命周期，保证多设备同时翻译时互不干扰
     */
    private val audioSaver: TranslationAudioSaver = TranslationAudioSaver()

    /**
     * 设备端录音实现
     *
     * 面对面翻译(手机+耳机)模式下录音由客户控制，SDK 内部不处理录音。
     */
    private var deviceRecordOp: RecordOpImpl? = null

    /**
     * 当前录音源
     *
     * 手机录音与设备录音互斥，只有当前录音源的数据才送入翻译。
     * 设备停止录音是异步命令，停止期间仍可能收到残余数据，需要在这里过滤。
     */
    private var activeRecordSource: Int = INVALID_AUDIO_SOURCE

    /**
     * 云翻译打印日志监听器
     */
    private val logListener: OnLogListener = OnLogListener { content ->
        runInMainThread { logMsg(content) }
    }

    /**
     * AI云翻译实现代理
     */
    private val aiTranslation: AITranslationImpl =
        AITranslationImpl(
            ConfigurationKit.getInstance().buildTranslationTestOption().also {
                JL_Log.d(tag, "init", "option : $it")
            },
            audioSaver = audioSaver,
            logListener = logListener
        )

    /**
     * 翻译功能实现类
     */
    private val translationOp: TranslationImpl = TranslationImpl(
        rcspController.rcspOp, //RCSP实现类
        aiTranslation, //云翻译实现代理
        null, TranslationOption().apply {
            translationWay =
                if (configurationKit.isEnableAutoSendData()) TranslationOption.TRANSLATION_WAY_AUTO
                else TranslationOption.TRANSLATION_WAY_FLOW_CONTROL
        }
    )

    /**
     * TWS状态信息(包含左右耳的位置和BLE地址)
     */
    private var twsStatus: TwsStatus? = null

    /**
     * 面对面翻译(左耳+右耳)模式下的左右耳设备
     */
    private var leftDevice: BluetoothDevice? = null
    private var rightDevice: BluetoothDevice? = null

    /**
     * 手机音量变化监听器
     */
    private var phoneVolumeObserver: ContentObserver? = null

    /**
     * 手机媒体音量变化广播是否已注册
     */
    private var isPhoneVolumeReceiverRegistered: Boolean = false

    /**
     * 最近一次同步到左右耳的手机音量百分比
     */
    private var lastSyncedPercent: Float = -1f

    /**
     * 最近一次把手机音量同步到左右耳的时间
     */
    private var lastPhoneVolumeSyncTime: Long = 0L

    /**
     * 最近一次由 App 下发到设备的音量（设备地址 -> 音量/时间），用于过滤设备回报
     */
    private val lastCommandedVolumes = ConcurrentHashMap<String, CommandedVolume>()


    private val translationCallback = object : TranslationCallback {

        override fun onModeChange(device: BluetoothDevice, mode: TranslationMode) {
            if (!BluetoothUtil.deviceEquals(this@TranslationViewModel.device, device)) return
            JL_Log.d(tag, "onModeChange by Device", "device : $device, $mode")
            logMsg("[onModeChange by Device] Device: $device, $mode")
            handleModeChange(mode)
        }

        override fun onReceiveAudioData(device: BluetoothDevice, audioData: AudioData) {
//            logMsg("[onReceiveAudioData by Device] Device: $device, $audioData")
            //设备主动进入录音模式时，音频只会走这个回调
            handleRecordAudio(audioData)
        }

        override fun onError(device: BluetoothDevice?, code: Int, message: String?) {
            logMsg("[onError by Device] Device: $device, code : $code, message : $message")
        }
    }

    private val btRcspEventCallback = object : BTRcspEventCallback() {

        override fun onVolumeChange(device: BluetoothDevice?, volume: VolumeInfo?) {
            handleEarVolumeChanged(device, volume)
        }

        override fun onPhoneCallStatusChange(device: BluetoothDevice?, status: Int) {
            //回调来电状态
            getMode()?.let { mode ->
                if (isWorking() && status == 1 && mode.mode != TranslationMode.MODE_CALL_TRANSLATION
                    && mode.mode != TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO
                    && mode.mode != TranslationMode.MODE_CALL_RECORD
                ) {
                    logMsg("[onPhoneCallStatusChange] The call came in. Stop the translation function.")
                    //非通话翻译模式，翻译过程中来电， APP主动退出翻译模式
                    exitMode()
                }
            }
        }
    }

    init {
        if (translationOp.isSupportTranslation) {
            // 新版本修改了配置方式，旧版本还是可以用下面的方式设置传输策略
            // BluetoothConstant.ENABLE_AUTO_SEND_DATA = configurationKit.isEnableAutoSendData()
            rcspController.addBTRcspEventCallback(btRcspEventCallback)
            translationOp.addTranslationCallback(translationCallback)
            syncDeviceState()
        }
        aiTranslation.translationTextListener = { result ->
            translationTextMLD.postValue(result)
        }
        val isInit = translationOp.isSupportTranslation && translationOp.isInit
        JL_Log.d(tag, "init", "TranslationImpl init result : $isInit")
        initMLD.postValue(isInit)
    }

    override fun onCleared() {
        super.onCleared()
        releaseEarVolume()
        stopRecordFile()
        stopSaveAudio()
        stopPhoneRecord()
        releaseDeviceRecord()
        rcspController.removeBTRcspEventCallback(btRcspEventCallback)
        translationOp.removeTranslationCallback(translationCallback)
        translationOp.destroy()
    }

    fun isForceUpdateResource(): Boolean =
        configurationKit.isNeedUpdateResource(HomeConstant.DIR_TRANSLATION)

    fun isSupportCallTranslationWithStereo(): Boolean =
        translationOp.isSupportCallTranslationWithStereo

    fun updateResourceVersion() {
        configurationKit.updateResourceVersion(getContext(), HomeConstant.DIR_TRANSLATION)
    }

    fun isInCall(): Boolean {
        val deviceInfo = rcspController.getDeviceInfo(device) ?: return false
        return deviceInfo.phoneStatus == 1
    }

    fun isWorking(): Boolean = translationOp.isWorking

    fun getMode(): TranslationMode? = translationOp.translationMode

    /**
     * 是否处于面对面翻译(左耳+右耳)模式
     */
    fun isFaceToFaceLeftAndRightEarMode(): Boolean =
        getMode()?.mode == TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR

    fun enterMode(
        translationMode: TranslationMode,
        sourceLanguage: String,
        targetLanguage: String
    ) {
        logMsg("Try to enter mode. $translationMode, sourceLanguage : $sourceLanguage, targetLanguage : $targetLanguage")
        aiTranslation.setTranslateLanguages(sourceLanguage, targetLanguage)
        if (translationMode.mode == TranslationMode.MODE_CALL_TRANSLATION
            && translationMode.audioType == Constants.AUDIO_TYPE_OPUS
            && isSupportCallTranslationWithStereo()
        ) { //通话翻译，且支持通话翻译立体声方案
            translationMode.let {
                it.mode = TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO
                it.channel = 2
            }
            logMsg("change mode. $translationMode")
        } else if (translationMode.mode == TranslationMode.MODE_CALL_RECORD) {
            if (isSupportCallTranslationWithStereo()) {
                translationMode.let {
                    it.audioType = Constants.AUDIO_TYPE_OPUS
                    it.channel = 2
                }
            } else {
                translationMode.let {
                    it.audioType = Constants.AUDIO_TYPE_JLA_V2
                    it.channel = 1
                }
            }
        }
        translationOp.enterMode(translationMode, object : TranslationCallback {
            override fun onModeChange(device: BluetoothDevice, mode: TranslationMode) {
                JL_Log.d(tag, "onModeChange by SDK", "device : $device, $mode")
                logMsg("[onModeChange by SDK] Device: $device, $mode")
                if (mode.mode == translationMode.mode) {
                    opResultMLD.postValue(
                        OpResult(
                            OP_ENTER_MODE,
                            OpResult.RES_SUCCESS,
                            data = mode
                        )
                    )
                }
                handleModeChange(mode)
            }

            override fun onReceiveAudioData(device: BluetoothDevice, audioData: AudioData) {
                JL_Log.d(tag, "onReceiveAudioData by SDK", "audioData : $audioData")
//                logMsg("[onReceiveAudioData by SDK] Device: $device, $audioData")
                //App主动进入录音模式时，音频只会走这个回调
                handleRecordAudio(audioData)
            }

            override fun onError(device: BluetoothDevice?, code: Int, message: String?) {
                JL_Log.w(tag, "onError by SDK", "code = $code, $message")
                logMsg("[onError by SDK] Device: $device, code : $code, message : $message")
                aiTranslation.handleResult(code)
                stopSaveAudio() //异常/断连不会回调空闲模式，需要在这里结束保存
                opResultMLD.postValue(OpResult(OP_ENTER_MODE, code, message ?: ""))
            }
        })
    }

    fun exitMode() {
        logMsg("Try to exit mode. ${getMode()}")
        translationOp.exitMode(object : OnRcspActionCallback<Int> {
            override fun onSuccess(device: BluetoothDevice?, message: Int?) {
                logMsg("Exit mode successful.")
                opResultMLD.postValue(OpResult(OP_EXIT_MODE, OpResult.RES_SUCCESS))
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                error?.let {
                    logMsg("Exit mode failed. code : ${it.subCode}, message : ${it.message}")
                    opResultMLD.postValue(OpResult(OP_EXIT_MODE, it.subCode, it.message))
                }
            }
        })
    }

    /**
     * 开始手机麦克风录音（面对面翻译(手机+耳机)模式）
     *
     * 该模式下录音由客户控制：先录手机一段话，再录设备一段话。
     */
    fun startPhoneRecord(): Boolean {
        val mode = getMode()
        if (mode?.mode != TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
            logMsg("Start phone recording denied. Only available in face-to-face translation (phone + headset) mode.")
            return false
        }
        //手机录音与设备录音互斥，先停止设备录音
        stopDeviceRecord()
        //只保留手机录音方向的翻译会话
        aiTranslation.setActiveRecordSource(AudioData.SOURCE_PHONE_MIC)
        //手机麦克风采集的 PCM 直接上传云端，不需要 OPUS 编码/解码
        val started = aiTranslation.startPhoneRecord()
        if (started) {
            activeRecordSource = AudioData.SOURCE_PHONE_MIC
        } else {
            aiTranslation.setActiveRecordSource(INVALID_AUDIO_SOURCE)
        }
        return started
    }

    /**
     * 停止手机麦克风录音
     */
    fun stopPhoneRecord() {
        aiTranslation.stopPhoneRecord()
        if (activeRecordSource == AudioData.SOURCE_PHONE_MIC) {
            activeRecordSource = INVALID_AUDIO_SOURCE
        }
        aiTranslation.setActiveRecordSource(INVALID_AUDIO_SOURCE)
    }

    /**
     * 开始设备端录音（面对面翻译(手机+耳机)模式）
     */
    fun startDeviceRecord() {
        val mode = getMode()
        if (mode?.mode != TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
            logMsg("Start device recording denied. Only available in face-to-face translation (phone + headset) mode.")
            return
        }
        //手机录音与设备录音互斥，先停止手机录音
        stopPhoneRecord()
        //只保留设备录音方向的翻译会话
        aiTranslation.setActiveRecordSource(AudioData.SOURCE_DEVICE_MIC)
        val recordOp = deviceRecordOp ?: RecordOpImpl(rcspController.rcspOp).also {
            it.addOnRecordStateCallback(deviceRecordCallback)
            deviceRecordOp = it
        }
        if (recordOp.isRecording(device)) {
            logMsg("Start device recording failed. Recording is in progress.")
            return
        }
        activeRecordSource = AudioData.SOURCE_DEVICE_MIC
        recordOp.startRecord(
            device,
            RecordParam(mode.audioType, mode.sampleRate / 1000, RecordParam.VAD_WAY_SDK),
            object : OnRcspActionCallback<Boolean> {
                override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                    logMsg("Start device recording successfully.")
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    if (activeRecordSource == AudioData.SOURCE_DEVICE_MIC) {
                        activeRecordSource = INVALID_AUDIO_SOURCE
                    }
                    logMsg("Start device recording failed. code : ${error?.subCode}, message : ${error?.message}")
                }
            })
    }

    /**
     * 停止设备端录音
     */
    fun stopDeviceRecord() {
        //停止录音是异步命令，先切换录音源，避免停止期间残余数据进入翻译
        if (activeRecordSource == AudioData.SOURCE_DEVICE_MIC) {
            activeRecordSource = INVALID_AUDIO_SOURCE
        }
        aiTranslation.setActiveRecordSource(INVALID_AUDIO_SOURCE)
        val recordOp = deviceRecordOp ?: return
        if (!recordOp.isRecording(device)) return
        recordOp.stopRecord(device, RecordState.REASON_STOP, null)
    }

    /**
     * 是否正在手机麦克风录音
     */
    fun isPhoneRecording(): Boolean =
        activeRecordSource == AudioData.SOURCE_PHONE_MIC && aiTranslation.isPhoneRecording()

    /**
     * 是否正在设备端录音
     */
    fun isDeviceRecording(): Boolean = activeRecordSource == AudioData.SOURCE_DEVICE_MIC

    /**
     * 是否处于面对面翻译(手机+耳机)模式
     */
    fun isFaceToFacePhoneHeadsetMode(): Boolean =
        getMode()?.mode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION

    private fun runInMainThread(runnable: Runnable) {
        val isInMainThread = Looper.getMainLooper().thread == Thread.currentThread()
        if (isInMainThread) {
            runnable.run()
        } else {
            viewModelScope.launch(Dispatchers.Main) {
                runnable.run()
            }
        }
    }

    private fun syncPhoneState() {
        JL_Log.d(tag, "syncPhoneState", "")
        rcspController.getDevSysInfo(
            device, AttrAndFunCode.SYS_INFO_FUNCTION_PUBLIC.toInt(),
            0x01 shl AttrAndFunCode.SYS_INFO_ATTR_PHONE_STATUS.toInt(), null
        )
    }

    private fun syncDeviceState() {
        val cfg = rcspController.getDeviceConfiguration(device)
        var twsCfg: TwsHeadsetConfiguration? = null
        if (cfg is TwsHeadsetConfiguration) {
            twsCfg = cfg
        }
        aiTranslation.twsCfg = twsCfg
        JL_Log.d(tag, "syncDeviceState", "twsCfg : $twsCfg")
        translationOp.requestTranslationMode(object : OnRcspActionCallback<TranslationMode> {
            override fun onSuccess(device: BluetoothDevice?, message: TranslationMode?) {
                opResultMLD.postValue(
                    OpResult<Any>(
                        OP_SYNC_TRANSLATION_MODE,
                        OpResult.RES_SUCCESS
                    ).apply { data = message })
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                opResultMLD.postValue(
                    OpResult<Any>(OP_SYNC_TRANSLATION_MODE, error?.subCode ?: -1)
                        .apply { message = error?.message ?: "" })
            }

        })
        syncPhoneState()
    }

    /**
     * 处理录音模式的音频
     *
     * 设备端录音("设备端持续录音"/"设备端主动录音")的音频不会走AITranslationImpl.writeAudio，
     * 由SDK的设备音频回调送到这里；手机端录音("手机端持续录音")的音频走
     * AITranslationImpl.phoneRecordListener，见[subscribePhoneRecordAudio]。
     * 设备主动进入模式和App主动进入模式分别走两个回调，两条路径由SDK保证互斥
     */
    private fun handleRecordAudio(audioData: AudioData) {
        if (getMode()?.mode != TranslationMode.MODE_RECORD) return
        recordFileHelper?.writeAudioData(audioData.audioData)
        audioSaver.saveAudio(audioData)
    }

    /**
     * 接入手机端录音的原始码流
     *
     * "手机端持续录音"由App采集音频并直接送入解码器，设备不上报音频，
     * 不接这份码流的话录音文件会一直是空的。
     */
    private fun subscribePhoneRecordAudio() {
        aiTranslation.phoneRecordListener = { audioData ->
            //保存器内部是OPUS解码，只接OPUS码流
            if (audioData.type == Constants.AUDIO_TYPE_OPUS) {
                recordFileHelper?.writeAudioData(audioData.audioData)
            }
        }
    }

    private fun startRecordFile(mode: TranslationMode) {
        stopRecordFile()
        if (null == recordFileHelper) {
            recordFileHelper = RecordFileHelper()
        }
        recordFileHelper?.let { helper ->
            val timeContent = AITranslationImpl.TIME_FORMAT.format(Calendar.getInstance().time)
            val filePath = "${
                FileUtil.createFilePath(
                    getContext(),
                    HomeConstant.DIR_RECORD
                )
            }/rec_${timeContent}.pcm"
            logMsg("Start saving audio files. $filePath")
            helper.start(filePath) { result ->
                runInMainThread {
                    if (StateResult.STATE_FINISH == result.state) {
                        if (result.isSuccess()) {
                            logMsg("Successfully saved the call recording file.\n File Path : ${result.data}")
                        } else {
                            logMsg("Failed to save the call recording file. code : ${result.code}, message : ${result.message}")
                        }
                    }
                }
            }
        }
        //手机端持续录音时设备不上报音频，需要把App采集的码流接到保存器
        if (mode.recordingStrategy == TranslationMode.STRATEGY_CUSTOM_RECORDING) {
            subscribePhoneRecordAudio()
        }
    }

    private fun stopRecordFile() {
        recordFileHelper?.let {
            //退出录音模式时打印文件路径，方便直接定位保存下来的录音文件
            logMsg("Stop saving audio files. path : ${it.currentFilePath}")
            it.stop()
        }
        recordFileHelper = null
        aiTranslation.phoneRecordListener = null
    }

    private fun startSaveAudio(mode: TranslationMode) {
        audioSaver.startSession(mode)?.let { dir ->
            logMsg("Start saving the original audio files. ${FileUtil.formatFilePath(dir)}")
        }
    }

    private fun stopSaveAudio() {
        if (!audioSaver.isSaving()) return
        logMsg("Stop saving the original audio files.")
        audioSaver.stopSession()
    }

    /**
     * 释放设备端录音
     */
    private fun releaseDeviceRecord() {
        if (activeRecordSource == AudioData.SOURCE_DEVICE_MIC) {
            activeRecordSource = INVALID_AUDIO_SOURCE
        }
        deviceRecordOp?.let {
            if (it.isRecording(device)) {
                it.stopRecord(device, RecordState.REASON_STOP, null)
            }
            it.removeOnRecordStateCallback(deviceRecordCallback)
            it.destroy()
        }
        deviceRecordOp = null
    }

    private fun handleModeChange(mode: TranslationMode) {
        modeChangeMLD.postValue(mode)
        if (mode.mode == TranslationMode.MODE_IDLE) {//空闲模式
            releaseEarVolume() //释放左右耳音量同步
            stopRecordFile() //停止录音文件保存
            stopSaveAudio() //停止上下行原始音频保存
            stopPhoneRecord() //停止手机录音
            releaseDeviceRecord() //释放设备录音
            return
        }
        if (mode.mode == TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR) {
            //进入面对面翻译(左耳+右耳)模式，初始化左右耳设备并同步手机音量
            initEarVolume()
        } else {
            releaseEarVolume()
        }
        startSaveAudio(mode) //开启上下行原始音频保存
        if (mode.mode == TranslationMode.MODE_RECORD) { //录音模式
            startRecordFile(mode) //开启录音文件保存
        }
    }

    /**
     * 初始化面对面翻译(左耳+右耳)模式的左右耳音量
     *
     * 该模式是TWS分离模式，左右耳音量不会自动同步，需要分别下发。
     */
    private fun initEarVolume() {
        translationOp.syncTwsStatus(object : OnRcspActionCallback<TwsStatus> {
            override fun onSuccess(device: BluetoothDevice?, message: TwsStatus?) {
                if (null == message) return
                twsStatus = message
                //根据耳朵位置找到对应的设备
                leftDevice = findDeviceByLocation(message, RoleInfo.LOCATION_LEFT)
                rightDevice = findDeviceByLocation(message, RoleInfo.LOCATION_RIGHT)
                if (null == leftDevice || null == rightDevice) {
                    logMsg("Failed to find the left or right device. twsStatus : $message")
                    return
                }
                logMsg("Find the left device : $leftDevice, right device : $rightDevice")
                //监听手机音量变化，并把手机音量同步到左右耳
                startListenPhoneVolume()
                syncPhoneVolumeToEars()
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                logMsg("Failed to sync TWS status. error : $error")
            }
        })
    }

    /**
     * 释放左右耳音量同步
     */
    private fun releaseEarVolume() {
        stopListenPhoneVolume()
        twsStatus = null
        leftDevice = null
        rightDevice = null
        lastSyncedPercent = -1f
        lastPhoneVolumeSyncTime = 0L
        lastCommandedVolumes.clear()
    }

    /**
     * 根据耳朵位置查找对应的设备
     *
     * TwsStatus只提供左右耳的BLE地址，需要和已连接设备的BLE地址(DeviceInfo#getBleAddr)做匹配。
     */
    private fun findDeviceByLocation(twsStatus: TwsStatus, location: Int): BluetoothDevice? {
        val deviceList = rcspController.connectedDeviceList
        if (deviceList.isNullOrEmpty()) return null
        val roleInfos = twsStatus.roleInfos
        if (roleInfos.isNullOrEmpty()) return null
        roleInfos.forEach { roleInfo ->
            if (roleInfo.location != location || !roleInfo.isSupportBle) return@forEach
            val bleAddress = roleInfo.bleAddress
            if (bleAddress.isNullOrEmpty()) return@forEach
            deviceList.forEach { device ->
                val deviceInfo = rcspController.getDeviceInfo(device)
                if (null != deviceInfo && !deviceInfo.bleAddr.isNullOrEmpty()
                    && bleAddress.equals(deviceInfo.bleAddr, ignoreCase = true)
                ) {
                    return device
                }
            }
        }
        return null
    }

    /**
     * 监听手机媒体音量变化
     *
     * Android 8.0 起媒体音量按输出设备分开存储，只监听 volume_music 不可靠，
     * 还需要监听系统的 VOLUME_CHANGED_ACTION 广播。
     */
    private fun startListenPhoneVolume() {
        if (null == phoneVolumeObserver) {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    super.onChange(selfChange)
                    syncPhoneVolumeToEars()
                }
            }
            phoneVolumeObserver = observer
            getContext().contentResolver.registerContentObserver(
                Settings.System.getUriFor(KEY_VOLUME_MUSIC), false, observer
            )
        }
        if (!isPhoneVolumeReceiverRegistered) {
            ContextCompat.registerReceiver(
                getContext(),
                phoneVolumeReceiver,
                IntentFilter(ACTION_VOLUME_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isPhoneVolumeReceiverRegistered = true
        }
    }

    private fun stopListenPhoneVolume() {
        phoneVolumeObserver?.let {
            getContext().contentResolver.unregisterContentObserver(it)
        }
        phoneVolumeObserver = null
        if (isPhoneVolumeReceiverRegistered) {
            try {
                getContext().unregisterReceiver(phoneVolumeReceiver)
            } catch (_: IllegalArgumentException) {
            }
            isPhoneVolumeReceiverRegistered = false
        }
    }

    /**
     * 把手机媒体音量同步到左右耳
     *
     * 手机音量只是输入值，实际音量以设备上报的音量为准。
     */
    private fun syncPhoneVolumeToEars() {
        val audioManager = getContext().getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val maxPhoneVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val phoneVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (maxPhoneVolume <= 0) return
        // 使用浮点百分比，避免 8/15 这类步骤被截断成 53% 后算出 8（正确应为 9）
        val percent = phoneVolume * 100f / maxPhoneVolume
        if (percent == lastSyncedPercent) return
        lastSyncedPercent = percent
        lastPhoneVolumeSyncTime = System.currentTimeMillis()
        logMsg(
            "Sync phone volume to ears. phone volume : $phoneVolume/$maxPhoneVolume, " +
                    "percent : ${String.format(Locale.ENGLISH, "%.1f", percent)}"
        )
        adjustEarVolume(RoleInfo.LOCATION_LEFT, percent)
        adjustEarVolume(RoleInfo.LOCATION_RIGHT, percent)
    }

    /**
     * 调节指定耳朵的音量
     *
     * @param location RoleInfo.LOCATION_LEFT 或 RoleInfo.LOCATION_RIGHT
     * @param percent 音量百分比(0 ~ 100)
     */
    private fun adjustEarVolume(location: Int, percent: Float) {
        val targetDevice = if (location == RoleInfo.LOCATION_LEFT) leftDevice else rightDevice
        if (null == targetDevice) {
            logMsg("The device of location($location) is null.")
            return
        }
        val maxVolume = rcspController.getMaxVolume(targetDevice)
        if (maxVolume <= 0) {
            logMsg("Invalid max volume. device : $targetDevice")
            return
        }
        val volume = Math.round(maxVolume * percent.coerceIn(0f, 100f) / 100f)
        logMsg("Adjust volume. device : $targetDevice, location : $location, volume : $volume")
        setEarVolume(targetDevice, location, volume)
    }

    /**
     * 按绝对音量值下发到指定耳朵
     */
    private fun setEarVolume(targetDevice: BluetoothDevice, location: Int, volume: Int) {
        val maxVolume = rcspController.getMaxVolume(targetDevice)
        if (maxVolume <= 0) {
            logMsg("Invalid max volume. device : $targetDevice")
            return
        }
        val targetVolume = volume.coerceIn(0, maxVolume)
        lastCommandedVolumes[targetDevice.address] =
            CommandedVolume(targetVolume, System.currentTimeMillis())
        rcspController.adjustVolume(targetDevice, targetVolume, object : OnRcspActionCallback<Boolean> {
            override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                JL_Log.d(tag, "setEarVolume", "device : $device, location : $location, volume : $targetVolume")
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                logMsg("Failed to adjust volume. device : $device, error : $error")
            }
        })
    }

    /**
     * 处理设备上报的音量变化
     *
     * 面对面翻译(左右耳)模式下，手机 AVRCP 绝对音量通常只会到其中一只耳朵，
     * 需要把变化镜像到另一只，保证左右耳音量一致。
     */
    private fun handleEarVolumeChanged(device: BluetoothDevice?, volume: VolumeInfo?) {
        if (!isFaceToFaceLeftAndRightEarMode() || null == device || null == volume) return
        JL_Log.d(tag, "handleEarVolumeChanged", "device : $device, volume : ${volume.volume}")
        val now = System.currentTimeMillis()
        // 手机音量同步期间，设备回报都是 App 自己下发的回声，直接忽略
        if (now - lastPhoneVolumeSyncTime <= VOLUME_ECHO_SUPPRESS_MS) return
        // 忽略 App 下发后设备回报的音量（允许 1 级偏差，规避取整差异）
        val commanded = lastCommandedVolumes[device.address]
        if (null != commanded
            && Math.abs(commanded.volume - volume.volume) <= 1
            && now - commanded.time <= VOLUME_ECHO_SUPPRESS_MS
        ) {
            return
        }
        val peerLocation = when {
            BluetoothUtil.deviceEquals(device, leftDevice) -> RoleInfo.LOCATION_RIGHT
            BluetoothUtil.deviceEquals(device, rightDevice) -> RoleInfo.LOCATION_LEFT
            else -> return
        }
        val peerDevice = if (peerLocation == RoleInfo.LOCATION_LEFT) leftDevice else rightDevice
        peerDevice ?: return
        val peerMaxVolume = rcspController.getMaxVolume(peerDevice)
        if (peerMaxVolume <= 0) return
        val targetVolume = volume.volume.coerceIn(0, peerMaxVolume)
        // 对端已经是目标音量，或刚刚下发过相同音量时，不再重复下发
        if (rcspController.getDeviceInfo(peerDevice)?.volume == targetVolume) return
        val peerCommanded = lastCommandedVolumes[peerDevice.address]
        if (null != peerCommanded && peerCommanded.volume == targetVolume
            && now - peerCommanded.time <= VOLUME_ECHO_SUPPRESS_MS
        ) {
            return
        }
        logMsg("Mirror volume. device : $peerDevice, location : $peerLocation, volume : $targetVolume")
        setEarVolume(peerDevice, peerLocation, targetVolume)
    }

    private fun formatTime(): String = timeFormat.format(Calendar.getInstance().time)

    private fun logMsg(content: String) {
        val log = CommonUtil.formatString("%s\t\t%s", formatTime(), content)
        JL_Log.d(tag, "logMsg", content)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            logMLD.value = log
        } else {
            logMLD.postValue(log)
        }
    }

    /**
     * 设备端录音回调
     *
     * 面对面翻译(手机+耳机)模式下设备录音由客户控制，设备回传的码流直接送入 AI 翻译会话。
     */
    private val deviceRecordCallback = object : OnRecordStateCallback {
        override fun onStateChange(device: BluetoothDevice, state: RecordState) {
            //手机录音与设备录音互斥，只转发当前录音源的设备数据
            if (activeRecordSource != AudioData.SOURCE_DEVICE_MIC) return
            when (state.state) {
                RecordState.RECORD_STATE_WORKING -> {
                    val param = state.recordParam
                    val data = state.voiceDataBlock
                    if (null != param && null != data && data.isNotEmpty()) {
                        aiTranslation.writeAudio(
                            AudioData(AudioData.SOURCE_DEVICE_MIC, param.voiceType, data)
                        )
                    }
                }

                RecordState.RECORD_STATE_IDLE -> {
                    activeRecordSource = INVALID_AUDIO_SOURCE
                    logMsg("Device recording stopped. reason : ${state.reason}")
                }
            }
        }
    }

    /**
     * 手机媒体音量变化广播
     */
    private val phoneVolumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_VOLUME_CHANGED) return
            val streamType = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
            if (streamType != AudioManager.STREAM_MUSIC) return
            syncPhoneVolumeToEars()
        }
    }

    /**
     * App 最近一次下发的设备音量
     */
    private data class CommandedVolume(val volume: Int, val time: Long)

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {

        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return TranslationViewModel(device) as T
        }
    }
}