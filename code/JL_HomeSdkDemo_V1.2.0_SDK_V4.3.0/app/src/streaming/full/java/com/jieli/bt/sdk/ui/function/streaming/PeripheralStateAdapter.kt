package com.jieli.bt.sdk.ui.function.streaming

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Spinner
import com.chad.library.adapter.base.BaseQuickAdapter
import com.chad.library.adapter.base.viewholder.BaseViewHolder
import com.jieli.bluetooth.bean.command.streaming.peripheral.CameraInfo
import com.jieli.bluetooth.bean.command.streaming.peripheral.MicInfo
import com.jieli.bluetooth.bean.command.streaming.peripheral.PeripheralInfo
import com.jieli.bluetooth.constant.Constants
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.streaming.CameraState
import com.jieli.bt.sdk.data.streaming.MicState
import com.jieli.bt.sdk.data.streaming.PeripheralState
import com.jieli.bt.sdk.data.streaming.StreamingConstant

/**
 * PeripheralStateAdapter
 * @author zqjasonZhong
 * @since 2026/10/22
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 外设状态适配器
 */
class PeripheralStateAdapter :
    BaseQuickAdapter<PeripheralState, BaseViewHolder>(R.layout.item_peripheral_param) {

    companion object {

        /**
         * 打印音频格式
         */
        fun audioType2String(audioType: Int): String {
            return when (audioType) {
                Constants.AUDIO_TYPE_PCM -> "PCM"
                Constants.AUDIO_TYPE_SPEEX -> "SPEEX"
                Constants.AUDIO_TYPE_OPUS -> "OPUS"
                Constants.AUDIO_TYPE_M_SBC -> "M-SBC"
                Constants.AUDIO_TYPE_JLA_V2 -> "JLA-V2"
                else -> "UNKNOWN($audioType)"
            }
        }

        /**
         * 字符串转换音频格式
         */
        fun string2AudioType(audioType: String?): Int {
            return when (audioType) {
                "PCM" -> Constants.AUDIO_TYPE_PCM
                "SPEEX" -> Constants.AUDIO_TYPE_SPEEX
                "OPUS" -> Constants.AUDIO_TYPE_OPUS
                "M-SBC" -> Constants.AUDIO_TYPE_M_SBC
                "JLA-V2" -> Constants.AUDIO_TYPE_JLA_V2
                else -> -1
            }
        }

        /**
         * 打印视频格式
         */
        fun videoCodecToString(codec: Int): String {
            return when (codec) {
                Constants.VIDEO_TYPE_JPEG -> "JPEG"
                Constants.VIDEO_TYPE_H264 -> "H264"
                else -> "UNKNOWN($codec)"
            }
        }

        /**
         * 字符串转换视频格式
         */
        fun string2VideoCodec(string: String?): Int {
            return when (string) {
                "JPEG" -> Constants.VIDEO_TYPE_JPEG
                "H264" -> Constants.VIDEO_TYPE_H264
                else -> -1
            }
        }
    }

    init {
        addChildClickViewIds(R.id.btn_state, R.id.btn_record)
    }

    override fun convert(holder: BaseViewHolder, item: PeripheralState) {
        val info = item.info
        when (info.type) {
            Constants.DEVICE_TYPE_MIC -> initMicStateUI(holder, item as MicState)
            Constants.DEVICE_TYPE_CAMERA -> initCameraStateUI(holder, item as CameraState)
            else -> {
                holder.setImageResource(R.id.iv_icon, R.drawable.ic_peripheral)
                holder.setText(
                    R.id.tv_name,
                    context.getString(R.string.peripheral_unknown) + info.number
                )
                holder.setGone(R.id.group_codec, true)
                holder.setGone(R.id.group_fps, true)
                holder.setGone(R.id.btn_state, true)
            }
        }
        updatePlayState(holder.getView(R.id.btn_state), item.state)
        updateRecordState(holder.getView(R.id.btn_record), item)
    }

    fun getSteamingPeripheralState(): PeripheralState? {
        return data.firstOrNull { it.state != StreamingConstant.STATE_TRANSMISSION_STOP }
    }

    fun updatePeripheralState(info: PeripheralInfo?, state: Int) {
        if (null == info) return
        val peripheralState = findItemByInfo(info) ?: return
        if (peripheralState.state != state) {
            peripheralState.state = state
            notifyItemChanged(getItemPosition(peripheralState))
        }
    }

    fun updatePeripheralRecord(info: PeripheralInfo?, isRecording: Boolean) {
        if (null == info) return
        val peripheralState = findItemByInfo(info) ?: return
        if (peripheralState.isRecording != isRecording) {
            peripheralState.isRecording = isRecording
            notifyItemChanged(getItemPosition(peripheralState))
        }
    }

    private fun findItemByInfo(info: PeripheralInfo): PeripheralState? {
        return data.firstOrNull { it.info == info }
    }

    private fun initMicStateUI(holder: BaseViewHolder, micState: MicState) {
        val info = micState.info as? MicInfo ?: return
        holder.setImageResource(R.id.iv_icon, R.drawable.ic_mic)
        holder.setText(
            R.id.tv_name,
            context.getString(R.string.peripheral_mic) + micState.info.number
        )
        holder.setVisible(R.id.group_codec, true)
        holder.setVisible(R.id.group_fps, true)
        holder.setText(R.id.tv_codec, context.getString(R.string.audio_type))
        holder.setText(R.id.tv_fps, context.getString(R.string.sample_rate))

        val spCodec = holder.getView<Spinner>(R.id.spinner_codec)
        val codecList = ArrayList<String>()
        val audioTypes = info.audioTypes
        var selectCodec = if (micState.audioType < 0) null else audioType2String(micState.audioType)
        audioTypes?.forEach { audioType ->
            val string = audioType2String(audioType)
            if (selectCodec == null &&
                (audioType == Constants.AUDIO_TYPE_PCM ||
                        audioType == Constants.AUDIO_TYPE_OPUS ||
                        audioType == Constants.AUDIO_TYPE_JLA_V2 ||
                        audioType == Constants.AUDIO_TYPE_SPEEX)
            ) {
                // AudioStreamPlayer只播放PCM，优先选择PCM
                selectCodec = string
            }
            codecList.add(string)
        }
        val adapter = ArrayAdapter(
            context, android.R.layout.simple_spinner_item, codecList
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spCodec.setOnItemSelectedListener(null)
        spCodec.adapter = adapter
        spCodec.setOnItemSelectedListener(object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?, view: View?, position: Int, id: Long
            ) {
                val codec = codecList.getOrNull(position) ?: return
                val audioType = string2AudioType(codec)
                if (audioType != -1) {
                    micState.audioType = audioType
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        })
        if (codecList.isNotEmpty()) {
            val selectIndex = selectCodec?.let { codecList.indexOf(it) } ?: 0
            spCodec.setSelection(selectIndex.coerceIn(0, codecList.lastIndex))
        }

        var sampleRate = micState.sampleRate
        if (sampleRate <= 0) {
            sampleRate = info.sampleRates?.firstOrNull() ?: 16000
        }
        val etSampleRate = holder.getView<EditText>(R.id.et_fps)
        bindNumberEditText(etSampleRate, sampleRate) { value ->
            if (value > 0) {
                micState.sampleRate = value
            }
        }
    }

    private fun initCameraStateUI(holder: BaseViewHolder, cameraState: CameraState) {
        val cameraInfo = cameraState.info as? CameraInfo ?: return
        holder.setImageResource(R.id.iv_icon, R.drawable.ic_camera)
        var name = context.getString(R.string.peripheral_camera) + cameraState.info.number
        name += "(${cameraInfo.width}x${cameraInfo.height})"
        holder.setText(R.id.tv_name, name)
        holder.setVisible(R.id.group_codec, true)
        holder.setVisible(R.id.group_fps, true)
        holder.setText(R.id.tv_codec, context.getString(R.string.codec))
        holder.setText(R.id.tv_fps, context.getString(R.string.fps))

        val spCodec = holder.getView<Spinner>(R.id.spinner_codec)
        val codecList = ArrayList<String>()
        val videoCodecs = cameraInfo.codecs
        var selectedCodec =
            if (cameraState.codec <= 0) null else videoCodecToString(cameraState.codec)
        videoCodecs?.forEach { codec ->
            val string = videoCodecToString(codec)
            if (selectedCodec == null &&
                (codec == Constants.VIDEO_TYPE_JPEG || codec == Constants.VIDEO_TYPE_H264)
            ) {
                selectedCodec = string
            }
            codecList.add(string)
        }
        val adapter = ArrayAdapter(
            context, android.R.layout.simple_spinner_item, codecList
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spCodec.setOnItemSelectedListener(null)
        spCodec.adapter = adapter
        spCodec.setOnItemSelectedListener(object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?, view: View?, position: Int, id: Long
            ) {
                val codec = codecList.getOrNull(position) ?: return
                val videoCodec = string2VideoCodec(codec)
                if (videoCodec != -1) {
                    cameraState.codec = videoCodec
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        })
        if (codecList.isNotEmpty()) {
            val selectIndex = selectedCodec?.let { codecList.indexOf(it) } ?: 0
            spCodec.setSelection(selectIndex.coerceIn(0, codecList.lastIndex))
        }

        var fps = cameraState.fps
        if (fps <= 0) {
            fps = cameraInfo.maxFps
        }
        val etFps = holder.getView<EditText>(R.id.et_fps)
        bindNumberEditText(etFps, fps) { value ->
            if (value > 0) {
                cameraState.fps = value
            }
        }
    }

    /**
     * 绑定数字输入框，避免ViewHolder复用时重复注册监听器
     */
    private fun bindNumberEditText(
        editText: EditText, value: Int, onValueChanged: (Int) -> Unit
    ) {
        val old = editText.getTag(R.id.tag_text_watcher) as? TextWatcher
        if (old != null) {
            editText.removeTextChangedListener(old)
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                val number = s?.toString()?.toIntOrNull() ?: 0
                if (number > 0) {
                    onValueChanged(number)
                }
            }
        }
        editText.setTag(R.id.tag_text_watcher, watcher)
        editText.addTextChangedListener(watcher)
        editText.setText(value.toString())
    }

    private fun updatePlayState(btnPlay: ImageButton, state: Int) {
        when (state) {
            StreamingConstant.STATE_TRANSMISSION_STOP ->
                btnPlay.setImageResource(R.drawable.ic_play)

            StreamingConstant.STATE_TRANSMISSION_START ->
                btnPlay.setImageResource(R.drawable.ic_pause)
        }
    }

    private fun updateRecordState(btnRecord: ImageButton, state: PeripheralState) {
        var isShowRecord = false
        if (state.state >= StreamingConstant.STATE_TRANSMISSION_START &&
            state is CameraState && state.codec == Constants.VIDEO_TYPE_JPEG
        ) {
            isShowRecord = true
        }
        btnRecord.visibility = if (isShowRecord) View.VISIBLE else View.GONE
        if (isShowRecord) {
            btnRecord.setImageResource(
                if (state.isRecording) R.drawable.ic_recording_red
                else R.drawable.ic_record_blue
            )
        }
    }
}
