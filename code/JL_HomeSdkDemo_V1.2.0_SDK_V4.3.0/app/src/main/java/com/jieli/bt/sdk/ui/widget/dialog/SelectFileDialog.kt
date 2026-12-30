package com.jieli.bt.sdk.ui.widget.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.bt.sdk.databinding.DialogSelectFileBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 选择文件对话框
 * @since 2024/1/25
 */
class SelectFileDialog private constructor(builder: Builder) : CommonDialog(builder) {
    private lateinit var mBinding: DialogSelectFileBinding
    private lateinit var mAdapter: SelectFileAdapter

    override fun createView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        mBinding = DialogSelectFileBinding.inflate(inflater, container, false)
        return mBinding.getRoot()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initUI()
        readFileList()
    }

    private fun initUI() {
        if (builder !is Builder) return
        val builder = this.builder
        mBinding.tvTitle.text = builder.title
        mBinding.btnCancel.setOnClickListener { _ -> dismiss() }
        mBinding.btnSure.setOnClickListener { _ ->
            val selectedFile = mAdapter.selectedFile
            if (null == selectedFile) {
                showTips("请选择文件")
                return@setOnClickListener
            }
            val callback = builder.callback
            callback?.onSelected(this@SelectFileDialog, selectedFile)
            dismiss()
        }

        mAdapter = SelectFileAdapter()
        mAdapter.setOnItemClickListener { _, _, position: Int ->
            mAdapter.updateSelectedFile(
                mAdapter.getItem(position)
            )
        }
        mBinding.rvFile.setLayoutManager(LinearLayoutManager(requireContext()))
        mBinding.rvFile.setAdapter(mAdapter)
    }

    private fun readFileList() {
        if (builder !is Builder) return
        val builder = this.builder
        lifecycleScope.launch(Dispatchers.IO) {
            val dirFile = File(builder.dirPath ?: "")
            val fileList: MutableList<File> = mutableListOf()
            if (!dirFile.exists()) {
                launch(Dispatchers.Main) {
                    mAdapter.setList(fileList)
                }
                return@launch
            }
            if (dirFile.isFile()) {
                launch(Dispatchers.Main) {
                    mAdapter.setList(fileList)
                }
                return@launch
            }
            val files = dirFile.listFiles()
            if (null == files || files.size == 0) {
                launch(Dispatchers.Main) {
                    mAdapter.setList(fileList)
                }
                return@launch
            }
            for (file in files) {
                if (file.isFile()) {
                    fileList.add(file)
                }
            }
            launch(Dispatchers.Main) {
                mAdapter.setList(fileList)
            }
        }
    }

    fun interface OnSelectFileCallback {
        fun onSelected(dialog: SelectFileDialog, file: File)
    }

    class Builder : CommonDialog.Builder() {
        var title: String? = null
            private set
        var dirPath: String? = null
            private set
        var callback: OnSelectFileCallback? = null
            private set

        init {
            cancelable = false
        }

        fun setTitle(title: String): Builder {
            this.title = title
            return this
        }

        fun setDirPath(dirPath: String): Builder {
            this.dirPath = dirPath
            return this
        }

        fun setCallback(callback: OnSelectFileCallback?): Builder {
            this.callback = callback
            return this
        }

        override fun build(): SelectFileDialog {
            return SelectFileDialog(this)
        }
    }
}
