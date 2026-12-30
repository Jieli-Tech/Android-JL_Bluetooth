package com.jieli.bt.sdk.ui.function.tanslation

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.AdapterView.OnItemSelectedListener
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.util.Consumer
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.tabs.TabLayout
import com.jieli.bluetooth.annotation.AudioType
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.bean.translation.TranslationMode.Mode
import com.jieli.bluetooth.bean.translation.TranslationMode.RecordingStrategy
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.interfaces.IActionCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.MyApplication
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.databinding.FragmentTranslationBinding
import com.jieli.bt.sdk.tool.ai.doubao.translate.model.Language.Language
import com.jieli.bt.sdk.tool.resource.ResourceManager
import com.jieli.bt.sdk.tool.translation.AITranslationImpl
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.common.CommonActivity
import com.jieli.bt.sdk.ui.widget.dialog.TipsDialog
import com.jieli.bt.sdk.util.PermissionUtil
import com.jieli.bt.sdk.util.ViewUtil
import com.jieli.bt.sdk.util.gone
import com.jieli.bt.sdk.util.show
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.PermissionUtils
import permissions.dispatcher.RuntimePermissions

/**
 * @author zqjasonZhong
 * @since 2025/1/1
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译功能页面
 */
@RuntimePermissions
class TranslationFragment : BaseFragment() {

    companion object {
        fun newInstance() = TranslationFragment()

        /**
         * 打印信息最大长度
         */
        const val LOG_MAX_SIZE = 2 * 1024 * 1024

        /**
         * 刷新间隔
         */
        const val REFRESH_INTERVAL = 500L

        /**
         * 刷新打印日志消息
         */
        const val MSG_REFRESH_LOG = 0x1010

        /**
         * 刷新录音按钮状态的延迟
         *
         * 设备录音是异步命令，点击后需要延迟刷新按钮文案
         */
        const val RECORD_BUTTON_REFRESH_DELAY = 300L

        /**
         * 语言下拉框位置：中文
         */
        private const val LANGUAGE_POSITION_ZH = 0

        /**
         * 语言下拉框位置：日语
         */
        private const val LANGUAGE_POSITION_JA = 1

        /**
         * 语言下拉框位置：英语
         */
        private const val LANGUAGE_POSITION_EN = 2

        /**
         * 内容页：翻译字幕
         */
        private const val TAB_SUBTITLE = 0

        /**
         * 内容页：日志信息
         */
        private const val TAB_LOG = 1
    }

    /**
     * UI处理
     */
    private lateinit var binding: FragmentTranslationBinding

    /**
     * 翻译字幕适配器
     */
    private lateinit var translationResultAdapter: TranslationResultAdapter

    /**
     * 逻辑实现
     */
    private lateinit var viewModel: TranslationViewModel

    /**
     * 日志缓存
     */
    private val logCache = StringBuilder()

    /**
     * UI处理
     */
    private val uiHandler: Handler = Handler(Looper.getMainLooper()) {
        if (it.what == MSG_REFRESH_LOG) {
            showLog()
        }
        return@Handler true
    }

    /**
     * 忽略电量优化回调
     */
    private val ignoreBatteryOptimizationsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {

    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentTranslationBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable(HomeConstant.KEY_DEVICE) as BluetoothDevice?
        if (device == null) {
            finish(0)
            return
        }
        viewModel = ViewModelProvider(
            this,
            TranslationViewModel.Factory(device)
        )[TranslationViewModel::class.java]
        initUI()
        addObserver()
        checkIgnoringBatteryOptimizations()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        clearLog()
        uiHandler.removeCallbacksAndMessages(null)
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onRequestPermissionsResult(requestCode, grantResults)
    }

    @NeedsPermission(value = [Manifest.permission.RECORD_AUDIO])
    fun onRecordAudioPermissionGrant() {
        dismissPermissionTipsDialog()
        //已经在翻译中（面对面翻译(手机+耳机)模式点击开始手机录音），授权后直接开始录音
        if (viewModel.isWorking()) {
            if (viewModel.startPhoneRecord()) {
                updateRecordButtonsUI()
            } else {
                showTips(getString(R.string.start_phone_record_failed))
            }
            return
        }
        binding.btnControl.performClick()
    }

    @OnShowRationale(value = [Manifest.permission.RECORD_AUDIO])
    fun onRecordAudioPermissionShowRationale(request: PermissionRequest) {
        request.proceed()
    }

    @OnPermissionDenied(value = [Manifest.permission.RECORD_AUDIO])
    fun onRecordAudioPermissionDenied() {
        dismissPermissionTipsDialog()
        showTipsDialog(
            getString(R.string.missing_permission),
            getString(R.string.tips_record_permission_denied)
        )
    }

    @SuppressLint("SetTextI18n")
    private fun initUI() {
        binding.viewToolBar.tvTitle.text = getString(R.string.translation_function)
        binding.viewToolBar.btnLeft.setOnClickListener { finish(0) }
        binding.viewToolBar.btnRight.setImageResource(R.drawable.ic_file_black)
        binding.viewToolBar.btnRight.setOnClickListener {
            CommonActivity.startCommonActivity(
                requireContext(),
                TranslationFileFragment::class.java.canonicalName
            )
        }

        binding.spinnerTranslationMode.setSelection(2)
        binding.spinnerAudioType.setSelection(2)
        binding.spinnerSourceLanguage.setSelection(LANGUAGE_POSITION_ZH)
        binding.spinnerTargetLanguage.setSelection(LANGUAGE_POSITION_EN)
        binding.etChannel.setText("1")
        binding.etSampleRate.setText("16000")

        binding.btnControl.setOnClickListener {
            if (viewModel.isWorking()) {
                viewModel.exitMode()
            } else {
                val mode = binding.spinnerTranslationMode.selectedItem as String
                val audioType = binding.spinnerAudioType.selectedItem as String
                val channel = getNumberFromEditText(binding.etChannel)
                val sampleRate = getNumberFromEditText(binding.etSampleRate)
                val recordingStrategy = binding.spinnerRecordingStrategy.selectedItem as String
                var strategy = findRecordingStrategy(recordingStrategy)
                val modeId = findModeIdByString(mode)
                if (modeId == -1) {
                    showTips(getString(R.string.op_failed))
                    return@setOnClickListener
                }
                if ((modeId == TranslationMode.MODE_CALL_TRANSLATION || modeId == TranslationMode.MODE_CALL_RECORD) && !viewModel.isInCall()) {
                    showTips(getString(R.string.call_translation_tips))
                    return@setOnClickListener
                }
                if ((modeId == TranslationMode.MODE_RECORD || modeId == TranslationMode.MODE_RECORDING_TRANSLATION)
                    && strategy == TranslationMode.STRATEGY_CUSTOM_RECORDING
                ) {
                    if (!PermissionUtils.hasSelfPermissions(
                            requireContext(),
                            Manifest.permission.RECORD_AUDIO
                        )
                    ) {
                        showPermissionTipsDialog(getString(R.string.record_permission_desc))
                        onRecordAudioPermissionGrantWithPermissionCheck()
                        return@setOnClickListener
                    }
                }
                val type = findAudioTypeByString(audioType)
                val isValidType: Boolean = when (modeId) {
                    TranslationMode.MODE_CALL_TRANSLATION, TranslationMode.MODE_CALL_RECORD -> {
                        type == Constants.AUDIO_TYPE_OPUS || type == Constants.AUDIO_TYPE_JLA_V2
                    }

                    else -> type == Constants.AUDIO_TYPE_OPUS
                }
                if (!isValidType) {
                    showTips(getString(R.string.unsupported_decode_format))
                    return@setOnClickListener
                }
                val isValidChannel: Boolean = when (modeId) {
                    TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO,
                    TranslationMode.MODE_CALL_RECORD -> channel <= 2

                    else -> channel == 1
                }
                if (!isValidChannel) {
                    showTips(getString(R.string.unsupported_channel))
                    return@setOnClickListener
                }
                if(modeId == TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR){
                    strategy = TranslationMode.STRATEGY_DEVICE_AUTO_RECORDING
                    binding.spinnerRecordingStrategy.setSelection(2)
                }

                val sourceLanguage = findLanguageByPosition(binding.spinnerSourceLanguage.selectedItemPosition)
                val targetLanguage = findLanguageByPosition(binding.spinnerTargetLanguage.selectedItemPosition)
                if (sourceLanguage == targetLanguage) {
                    showTips(getString(R.string.same_language_tips))
                    return@setOnClickListener
                }

                showLoading()
                viewModel.enterMode(
                    TranslationMode(
                        modeId, type,
                        channel, sampleRate
                    ).setRecordingStrategy(strategy), sourceLanguage, targetLanguage
                )
            }
        }

        binding.btnClearLog.setOnClickListener {
            clearLog()
        }

        binding.btnRecord.setOnLongClickListener {
            /* getString(R.string.send_test_audio_tips).let {
                 printLog(it)
                 showTips(it)
             }
             viewModel.transferTestResult()*/
            true
        }

        binding.btnPhoneRecord.setOnClickListener {
            if (viewModel.isPhoneRecording()) {
                viewModel.stopPhoneRecord()
            } else {
                if (!PermissionUtils.hasSelfPermissions(
                        requireContext(),
                        Manifest.permission.RECORD_AUDIO
                    )
                ) {
                    showPermissionTipsDialog(getString(R.string.record_permission_desc))
                    onRecordAudioPermissionGrantWithPermissionCheck()
                    return@setOnClickListener
                }
                if (!viewModel.startPhoneRecord()) {
                    showTips(getString(R.string.start_phone_record_failed))
                    return@setOnClickListener
                }
            }
            //手机录音与设备录音互斥，另一路的停止可能是异步命令，延迟刷新按钮状态
            updateRecordButtonsUI()
            uiHandler.postDelayed({ updateRecordButtonsUI() }, RECORD_BUTTON_REFRESH_DELAY)
        }

        binding.btnDeviceRecord.setOnClickListener {
            if (viewModel.isDeviceRecording()) {
                viewModel.stopDeviceRecord()
            } else {
                viewModel.startDeviceRecord()
            }
            //设备录音是异步命令，延迟刷新按钮状态
            updateRecordButtonsUI()
            uiHandler.postDelayed({ updateRecordButtonsUI() }, RECORD_BUTTON_REFRESH_DELAY)
        }

        binding.spinnerTranslationMode.onItemSelectedListener = object : OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                val modeId =
                    findModeIdByString(binding.spinnerTranslationMode.selectedItem as String)
                updateRecordingStrategy(modeId, TranslationMode.STRATEGY_DEVICE_ALWAYS_RECORDING)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {

            }
        }

        binding.spinnerRecordingStrategy.onItemSelectedListener = object : OnItemSelectedListener {

            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                updateRecordingStrategy(
                    findModeIdByString(binding.spinnerTranslationMode.selectedItem as String),
                    findRecordingStrategy(
                        binding.spinnerRecordingStrategy.getItemAtPosition(
                            position
                        ) as String
                    )
                )
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {

            }
        }

        binding.tvLogcat.movementMethod = ScrollingMovementMethod.getInstance()
        binding.tvLogcat.isLongClickable = false
        translationResultAdapter = TranslationResultAdapter()
        binding.rvTranslationResult.layoutManager = LinearLayoutManager(requireContext())
        binding.rvTranslationResult.adapter = translationResultAdapter
        initContentTabs()
    }

    private fun addObserver() {
        viewModel.deviceStateMLD.observe(viewLifecycleOwner) {
            if (!BluetoothUtil.deviceEquals(viewModel.device, it.device)) return@observe
            if (it.state != StateCode.CONNECTION_OK) {
                finish(0)
            }
        }
        viewModel.initMLD.observe(viewLifecycleOwner) {
            if (!it) {
                showTips(getString(R.string.translation_func_init_failed))
                finish()
                return@observe
            }
            updateControlBtnUI(viewModel.isWorking())
            loadTestData()
        }
        viewModel.modeChangeMLD.observe(viewLifecycleOwner) {
            dismissLoading()
            updateModeInfo(it)
        }
        viewModel.opResultMLD.observe(viewLifecycleOwner) {
            if (!it.isSuccess()) {
                val op = when (it.op) {
                    TranslationViewModel.OP_ENTER_MODE -> {
                        dismissLoading()
                        getString(R.string.op_enter_mode)
                    }
                    TranslationViewModel.OP_EXIT_MODE -> getString(R.string.op_exit_mode)
                    TranslationViewModel.OP_READ_MODE -> getString(R.string.op_read_mode)
                    else -> it.op.toString()
                }
                showTips(
                    CommonUtil.formatString(
                        "%s%s.\n%s: %s, %s : %s.",
                        op,
                        getString(R.string.op_failed),
                        getString(R.string.err_code),
                        CommonUtil.formatInt(it.code),
                        getString(R.string.err_msg),
                        it.message
                    )
                )
            }
        }
        viewModel.logMLD.observe(viewLifecycleOwner) {
            if (!isFragmentValid) return@observe
            printLog(it)
        }
        viewModel.translationTextMLD.observe(viewLifecycleOwner) {
            appendTranslationResult(it)
        }
    }

    private fun getNumberFromEditText(et: EditText): Int = try {
        et.text.toString().trim().toInt()
    } catch (_: Exception) {
        0
    }

    @Mode
    private fun findModeIdByString(model: String): Int = when (model) {
        getString(R.string.mode_idle) -> // 0
            TranslationMode.MODE_IDLE

        getString(R.string.mode_record) -> // 1
            TranslationMode.MODE_RECORD

        getString(R.string.mode_recording_translation) ->  //2
            TranslationMode.MODE_RECORDING_TRANSLATION

        getString(R.string.mode_call_translation) -> //3
            TranslationMode.MODE_CALL_TRANSLATION

        getString(R.string.mode_audio_translation) ->//4
            TranslationMode.MODE_AUDIO_TRANSLATION

        getString(R.string.mode_face_to_face_translation) -> //5
            TranslationMode.MODE_FACE_TO_FACE_TRANSLATION

        getString(R.string.mode_call_record) -> //7
            TranslationMode.MODE_CALL_RECORD

        getString(R.string.mode_f2f_translation_left_right_ear) -> //8
            TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR

        else -> -1
    }

    @StringRes
    private fun findModeStringResId(@Mode mode: Int): Int = when (mode) {
        TranslationMode.MODE_RECORD -> R.string.mode_record
        TranslationMode.MODE_RECORDING_TRANSLATION -> R.string.mode_recording_translation
        TranslationMode.MODE_CALL_TRANSLATION,
        TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO -> R.string.mode_call_translation
        TranslationMode.MODE_AUDIO_TRANSLATION -> R.string.mode_audio_translation
        TranslationMode.MODE_FACE_TO_FACE_TRANSLATION -> R.string.mode_face_to_face_translation
        TranslationMode.MODE_CALL_RECORD -> R.string.mode_call_record
        TranslationMode.MODE_F2F_TRANSLATION_LEFT_AND_RIGHT_EAR ->
            R.string.mode_f2f_translation_left_right_ear
        else -> R.string.translation_function
    }

    private fun findPositionByMode(@Mode mode: Int): Int {
        val itemCount = binding.spinnerTranslationMode.adapter.count
        val maxPosition = if (itemCount > 0) itemCount - 1 else 0
        return when (mode) {
            TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO -> {
                TranslationMode.MODE_CALL_TRANSLATION
            }

            TranslationMode.MODE_CALL_RECORD -> {
                (mode - 1).coerceAtMost(maxPosition)
            }

            else -> {
                mode.coerceAtMost(maxPosition)
            }
        }
    }

    @AudioType
    private fun findAudioTypeByString(audioType: String): Int = when (audioType) {
        getString(R.string.audio_type_pcm) ->
            Constants.AUDIO_TYPE_PCM

        getString(R.string.audio_type_speex) ->
            Constants.AUDIO_TYPE_SPEEX

        getString(R.string.audio_type_opus) ->
            Constants.AUDIO_TYPE_OPUS

        getString(R.string.audio_type_msbc) ->
            Constants.AUDIO_TYPE_M_SBC

        getString(R.string.audio_type_jla_v2) ->
            Constants.AUDIO_TYPE_JLA_V2

        else -> -1
    }

    @RecordingStrategy
    private fun findRecordingStrategy(strategy: String): Int = when (strategy) {
        getString(R.string.strategy_device_always_recording) -> TranslationMode.STRATEGY_DEVICE_ALWAYS_RECORDING
        getString(R.string.strategy_device_auto_recording) -> TranslationMode.STRATEGY_DEVICE_AUTO_RECORDING
        else -> TranslationMode.STRATEGY_CUSTOM_RECORDING
    }

    /**
     * 初始化内容页 Tab（翻译字幕 / 日志信息）
     */
    private fun initContentTabs() {
        binding.tabContent.addTab(
            binding.tabContent.newTab().setText(R.string.translation_subtitle),
            false
        )
        binding.tabContent.addTab(
            binding.tabContent.newTab().setText(R.string.logcat_info),
            false
        )
        binding.tabContent.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                updateContentPanel(tab?.position ?: TAB_LOG)
            }

            override fun onTabUnselected(tab: TabLayout.Tab?) {
            }

            override fun onTabReselected(tab: TabLayout.Tab?) {
            }
        })
        binding.tabContent.getTabAt(TAB_LOG)?.select()
    }

    private fun updateContentPanel(position: Int) {
        val isSubtitle = position == TAB_SUBTITLE
        binding.rvTranslationResult.apply {
            if (isSubtitle) show() else gone()
        }
        binding.tvLogcat.apply {
            if (isSubtitle) gone() else show()
        }
        //清空日志按钮只在日志页显示
        binding.btnClearLog.apply {
            if (isSubtitle) gone() else show()
        }
    }

    private fun updateControlBtnUI(isWorking: Boolean) {
        binding.btnControl.apply {
            if (isWorking) {
                requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                text = getString(R.string.stop_translating)
                setTextColor(ContextCompat.getColor(requireContext(), R.color.red_F12C2C))
            } else {
                requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                text = getString(R.string.start_translating)
                setTextColor(ContextCompat.getColor(requireContext(), R.color.main_color))
            }
        }
        //翻译中隐藏参数区
        binding.tvTranslationParam.apply {
            if (isWorking) gone() else show()
        }
        binding.clTranslationParam.apply {
            if (isWorking) gone() else show()
        }
        //面对面翻译(手机+耳机)模式下录音由客户控制，仅在该模式且翻译中显示录音按钮
        val isShowRecordButtons = isWorking && viewModel.isFaceToFacePhoneHeadsetMode()
        binding.llRecordButtons.apply {
            if (isShowRecordButtons) {
                show()
                updateRecordButtonsUI()
            } else {
                gone()
            }
        }
    }

    private fun updateRecordButtonsUI() {
        binding.btnPhoneRecord.text = getString(
            if (viewModel.isPhoneRecording()) R.string.stop_phone_record
            else R.string.start_phone_record
        )
        binding.btnDeviceRecord.text = getString(
            if (viewModel.isDeviceRecording()) R.string.stop_device_record
            else R.string.start_device_record
        )
    }

    private fun findLanguageByPosition(position: Int): String = when (position) {
        LANGUAGE_POSITION_ZH -> Language.LANG_ZH
        LANGUAGE_POSITION_JA -> Language.LANG_JA
        else -> Language.LANG_EN
    }

    private fun appendTranslationResult(result: AITranslationImpl.TranslationTextResult) {
        if (!isFragmentValid) return
        JL_Log.d(tag, "appendTranslationResult", "result : $result")
        translationResultAdapter.addData(result)
        binding.rvTranslationResult.scrollToPosition(translationResultAdapter.itemCount - 1)
    }

    private fun updateModeInfo(mode: TranslationMode) {
        val modeId = findPositionByMode(mode.mode)
        updateControlBtnUI(viewModel.isWorking())
        binding.viewToolBar.tvTitle.text = getString(
            if (mode.mode == TranslationMode.MODE_IDLE) R.string.translation_function
            else findModeStringResId(mode.mode)
        )
        if (mode.mode != TranslationMode.MODE_IDLE) {
            //进入新的翻译会话时清空上一轮字幕
            translationResultAdapter.setNewData(null)
        }
        //翻译中默认展示字幕，退出后回到日志；录音/通话录音模式没有字幕，保持日志页
        val tabIndex = when (mode.mode) {
            TranslationMode.MODE_IDLE,
            TranslationMode.MODE_RECORD,
            TranslationMode.MODE_CALL_RECORD -> TAB_LOG
            else -> TAB_SUBTITLE
        }
        binding.tabContent.getTabAt(tabIndex)?.select()
        binding.spinnerTranslationMode.setSelection(modeId)
        binding.spinnerAudioType.setSelection(mode.audioType)
        binding.etChannel.setText(mode.channel.toString())
        binding.etSampleRate.setText(mode.sampleRate.toString())
        updateRecordingStrategy(mode.mode, mode.recordingStrategy)
    }

    /**
     * 更新翻译语言选择的显示
     *
     * 空闲、录音、通话录音模式不使用翻译语言，隐藏该区域。
     */
    private fun updateLanguageUI(@Mode mode: Int) {
        val isShow = when (mode) {
            TranslationMode.MODE_IDLE,
            TranslationMode.MODE_RECORD,
            TranslationMode.MODE_CALL_RECORD -> false
            else -> true
        }
        binding.llLanguage.apply {
            if (isShow) show() else gone()
        }
    }

    private fun updateRecordingStrategy(mode: Int, strategy: Int) {
        updateLanguageUI(mode)
        val isShowUI =
            mode == TranslationMode.MODE_RECORD || mode == TranslationMode.MODE_RECORDING_TRANSLATION
        binding.groupRecordingStrategy.apply {
            if (isShowUI) {
                show()
            } else {
                gone()
            }
        }
        /*val showRecordBtn = isShowUI && strategy == TranslationMode.STRATEGY_CUSTOM_RECORDING
        binding.btnRecord.apply {
            if (showRecordBtn) {
                show()
            } else {
                gone()
            }
        }*/
        if (!isShowUI) {
            return
        }
        binding.spinnerRecordingStrategy.setSelection(strategy)
    }

    private fun loadTestData() {
        ResourceManager.syncResource(
            requireContext(),
            arrayOf(HomeConstant.DIR_TRANSLATION),
            viewModel.isForceUpdateResource(),
            object : IActionCallback<Boolean> {
                override fun onSuccess(message: Boolean?) {
                    JL_Log.d(TAG, "loadTestData", "" + message)
                    if (message == true) {
                        viewModel.updateResourceVersion()
                        showTips(getString(R.string.sync_resource_successfully))
                    }
                }

                override fun onError(error: BaseError?) {

                }
            })
    }

    private fun addLog(text: String, isAppend: Boolean = true) {
        binding.tvLogcat.let {
            if (!isAppend) {
                it.text = text
                it.scrollTo(0, 0)
            } else {
                val log: String = binding.tvLogcat.getText().toString().trim()
                if (log.length >= LOG_MAX_SIZE) {
                    JL_Log.d(tag, "addLog", "log len over limit. clear log")
                    it.text = ""
                }
                it.append(text)
//                it.append("\n")
                val offset: Int = ViewUtil.getTextViewHeight(it)
                if (offset > it.height) {
                    it.scrollTo(0, offset - it.height)
                }
            }
        }
    }

    private fun showLog() {
        synchronized(logCache) {
            val logs = logCache.toString()
            logCache.setLength(0) //清空缓存
            addLog(logs)
        }
    }

    private fun printLog(content: String) {
        synchronized(logCache) {
            logCache.append(content).append("\n")
            if (!uiHandler.hasMessages(MSG_REFRESH_LOG)) {
                uiHandler.sendEmptyMessageDelayed(MSG_REFRESH_LOG, REFRESH_INTERVAL)
            }
        }
    }

    private fun clearLog() {
        uiHandler.removeMessages(MSG_REFRESH_LOG)
        synchronized(logCache) {
            logCache.setLength(0)
        }
        addLog("", false)
    }

    private fun checkIgnoringBatteryOptimizations() {
        //应用已经处于白名单
        if (PermissionUtil.isIgnoringBatteryOptimizations(requireContext())
            || MyApplication.application.isBanIgnoreBatteryOptimizations
        ) return
        TipsDialog.Builder()
            .title(getString(R.string.tips))
            .content(getString(R.string.tips_ignore_battery_optimizations))
            .cancelBtn(getString(R.string.not_setting)) { dialog, _ ->
                dialog.dismiss()
                MyApplication.application.isBanIgnoreBatteryOptimizations = true
            }
            .confirmBtn(getString(R.string.go_to_setting)) { dialog, _ ->
                dialog.dismiss()
                MyApplication.application.isBanIgnoreBatteryOptimizations = true
                requestIgnoreBatteryOptimizations {
                    if (!it) {
                        showTipsDialog(
                            getString(R.string.setting_failure),
                            getString(R.string.tips_ignore_battery_optimizations_denied)
                        )
                    }
                }
            }.also {
                it.cancelable = false
                it.build().show(childFragmentManager, TipsDialog::class.simpleName)
            }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations(callback: Consumer<Boolean>? = null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            callback?.accept(false)
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            intent.setData(("package:" + requireContext().packageName).toUri())
            ignoreBatteryOptimizationsLauncher.launch(intent)
            callback?.accept(true)
        } catch (_: Exception) {
            callback?.accept(false)
        }
    }

    private fun showTipsDialog(title: String = getString(R.string.tips), content: String) {
        if (!isFragmentValid) return
        TipsDialog.Builder()
            .title(title)
            .content(content)
            .confirmBtn { dialog, _ ->
                dialog.dismiss()
            }.also {
                it.cancelable = false
                it.build().show(childFragmentManager, TipsDialog::class.simpleName)
            }
    }
}