package com.jieli.bt.sdk.ui.function.replace_tone

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import com.jieli.bluetooth.bean.tone.ToneBlockInfo
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.constant.HomeConstant
import com.jieli.bt.sdk.data.result.OpResult
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.data.tone.ToneFile
import com.jieli.bt.sdk.databinding.FragmentReplaceToneBinding
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.common.CommonActivity
import com.jieli.bt.sdk.ui.widget.dialog.SelectFileDialog
import com.jieli.bt.sdk.util.FileUtil

/**
 * ReplaceToneFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 替换提示音文件界面
 * @since 2024/1/25
 */
class ReplaceToneFragment : BaseFragment() {

    private lateinit var binding: FragmentReplaceToneBinding
    private lateinit var viewModel: ReplaceToneViewModel
    private lateinit var adapter: ToneFileAdapter

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentReplaceToneBinding.inflate(inflater, container, false)
        return binding.getRoot()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val device = arguments?.getParcelable(HomeConstant.KEY_DEVICE) as BluetoothDevice?
        if (device == null) {
            finish(0)
            return
        }
        viewModel = ViewModelProvider(
            this,
            ReplaceToneViewModel.Factory(device)
        )[ReplaceToneViewModel::class.java]
        initUI()
        addObserver()
        viewModel.syncResource(requireContext().applicationContext)
    }

    private fun initUI() {
        if (requireActivity() is CommonActivity) {
            (requireActivity() as CommonActivity).customExit = {
                if (viewModel.isReplacing) {
                    showTips(getString(R.string.replacing_tips))
                } else {
                    finish()
                }
                true
            }
        }

        binding.tvToneBlockInfo.text = getString(R.string.initializing)

        binding.btnReplaceTone.setEnabled(false)
        binding.btnReplaceTone.setBackgroundResource(R.drawable.bg_c45_gray_shape)
        binding.btnReplaceTone.setOnClickListener { _ -> tryToReplaceTone() }

        adapter = ToneFileAdapter()
        adapter.setOnItemChildClickListener { _, _, position ->
            val toneFile: ToneFile = adapter.getItem(position)
            showSelectFileDialog(toneFile)
        }
        binding.rvToneList.setLayoutManager(LinearLayoutManager(requireContext()))
        binding.rvToneList.setAdapter(adapter)
    }

    private fun addObserver() {
        viewModel.deviceStateMLD.observe(getViewLifecycleOwner()) { connection ->
            if (connection.state != StateCode.CONNECTION_OK) {
                finish()
            }
        }
        viewModel.initMLD.observe(getViewLifecycleOwner()) { result ->
            this.updateInitState(result)
        }
        viewModel.syncResMLD.observe(getViewLifecycleOwner()) { syncResult ->
            syncResult?.let { result ->
                if (result.state == StateResult.STATE_WORKING) {
                    showLoading(getString(R.string.sync_resources))
                    return@observe
                }
                dismissLoading()
                if (result.state == StateResult.STATE_FINISH) {
                    if (result.isSuccess()) {
                        showTips(getString(R.string.sync_res_success))
                    } else {
                        JL_Log.w(
                            TAG,
                            "Failed to sync resource. code = ${CommonUtil.formatInt(result.code)}, ${result.message}",
                        )
                        showTips(getString(R.string.sync_res_failure))
                    }
                }
            }
        }
        viewModel.toneBlockInfoMLD.observe(getViewLifecycleOwner()) { result ->
            dismissLoading()
            result?.let {
                if (it.isSuccess()) {
                    updateBlockInfo(it.data)
                    return@observe
                }
                binding.groupBlockInfo.setVisibility(View.GONE)
                JL_Log.w(
                    TAG,
                    "Failed to request tone block info. code = ${CommonUtil.formatInt(it.code)}, ${it.message}."
                )
                showTips(getString(R.string.request_block_info_failure))
            }
        }
        viewModel.replaceStateMLD.observe(getViewLifecycleOwner()) { stateResult ->
            stateResult?.let { state ->
                if (state.state == StateResult.STATE_WORKING) {
                    showLoading(getString(R.string.replacing))
                    return@observe
                }
                dismissLoading()
                if (state.state == StateResult.STATE_FINISH) {
                    if (state.isSuccess()) {
                        showTips(getString(R.string.replace_tone_success))
                        return@observe
                    }
                    JL_Log.w(
                        TAG,
                        "Replacement file failed. code = ${CommonUtil.formatInt(state.code)}, ${state.message}."
                    )
                    showTips(getString(R.string.replace_tone_failure))
                }
            }
        }

    }

    private fun updateInitState(result: OpResult<Boolean>) {
        if (result.isSuccess()) {
            val isInit = result.data ?: false
            if (isInit) {
                showLoading(getString(R.string.sync_resources))
                viewModel.readToneBlockInfo()
            }
            binding.btnReplaceTone.setEnabled(isInit)
            binding.btnReplaceTone.setBackgroundResource(if (isInit) R.drawable.bg_btn_c45_blue_gray_selector else R.drawable.bg_c45_gray_shape)
            binding.tvToneBlockInfo.text =
                if (isInit) getString(R.string.tone_block_info) else getString(
                    R.string.not_support_function
                )
            return
        }
        JL_Log.w(
            TAG,
            "Initialization failed. code : ${CommonUtil.formatInt(result.code)}, ${result.message}"
        )
        binding.btnReplaceTone.setEnabled(false)
        binding.btnReplaceTone.setBackgroundResource(R.drawable.bg_c45_gray_shape)
        binding.tvToneBlockInfo.text = getString(R.string.init_failed)
    }

    private fun updateBlockInfo(info: ToneBlockInfo?) {
        binding.groupBlockInfo.setVisibility(if (null == info) View.GONE else View.VISIBLE)
        if (null == info) return
        binding.tvFileName.text = CommonUtil.formatString(
            "%s: %s",
            getString(R.string.file_name),
            info.fileName
        )
        binding.tvBlockSize.text = CommonUtil.formatString(
            "%s: %d Bytes",
            getString(R.string.block_size),
            info.blockSize
        )
        binding.tvMaxNum.text = CommonUtil.formatString(
            "%s: %d",
            getString(R.string.tone_max_num),
            info.maxNum
        )

        val list: MutableList<ToneFile> = ArrayList()
        info.tones?.let {
            for (toneInfo in it) {
                JL_Log.d(TAG, "updateBlockInfo", "" + toneInfo)
                list.add(ToneFile(toneInfo.index, toneInfo.name, toneInfo.nickname))
            }
        }
        adapter.setList(list)
    }

    private fun tryToReplaceTone() {
        val blockInfo = viewModel.toneBlockInfo
        if (null == blockInfo) {
            showTips(getString(R.string.missing_block_info))
            return
        }
        val list: MutableList<ToneFile> = adapter.selectedToneList
        val toneSize = if (blockInfo.tones == null) 0 else blockInfo.tones.size
        if (toneSize == 0 || list.size != toneSize) {
            showTips(getString(R.string.select_tone_not_enough_tips, list.size, toneSize))
            return
        }
        viewModel.replaceToneFile(list, binding.cbReboot.isChecked)
    }

    private fun showSelectFileDialog(toneFile: ToneFile) {
        val dirPath = FileUtil.createFilePath(requireContext(), HomeConstant.DIR_TONE)
        SelectFileDialog.Builder()
            .setDirPath(dirPath)
            .setTitle(getString(R.string.select_tone))
            .setCallback { _, file ->
                toneFile.file = file
                adapter.notifyItemChanged(adapter.getItemPosition(toneFile))
            }.build().show(getChildFragmentManager(), SelectFileDialog::class.java.getSimpleName())
    }

    companion object {
        fun newInstance(): ReplaceToneFragment {
            return ReplaceToneFragment()
        }
    }
}