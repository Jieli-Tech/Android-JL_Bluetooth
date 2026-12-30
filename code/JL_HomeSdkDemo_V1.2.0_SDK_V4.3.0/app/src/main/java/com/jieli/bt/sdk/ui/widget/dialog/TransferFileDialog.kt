package com.jieli.bt.sdk.ui.widget.dialog

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.jieli.bt.sdk.databinding.DialogFileTransferBinding
import java.util.Locale

/**
 * TransferFileDialog
 * @author zqjasonZhong
 * @since 2025/5/14
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 传输文件对话框
 */
class TransferFileDialog private constructor(builder: Builder) : CommonDialog(builder) {

    private lateinit var binding: DialogFileTransferBinding

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        DialogFileTransferBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
    }

    fun updateProgress(progress: Int) {
        if (!isShow) return
        binding.pbProgress.progress = progress
        binding.tvProgress.text = String.format(Locale.ENGLISH, "正在传输, 进度: %d%%", progress)
    }

    private fun initUI() {
        if (builder !is Builder) return
        binding.tvTitle.text = builder.fileName
        updateProgress(builder.progress)
    }

    class Builder(val fileName: String) : CommonDialog.Builder() {
        var progress: Int = 0

        init {
            cancelable = false
            widthRate = 1.0f
            gravity = Gravity.BOTTOM
        }

        fun setProgress(progress: Int): Builder {
            this@Builder.progress = progress
            return this
        }

        override fun build(): TransferFileDialog = TransferFileDialog(this)
    }
}