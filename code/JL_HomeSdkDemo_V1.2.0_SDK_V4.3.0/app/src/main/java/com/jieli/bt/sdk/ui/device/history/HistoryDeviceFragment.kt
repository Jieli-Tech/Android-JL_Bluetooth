package com.jieli.bt.sdk.ui.device.history

import android.app.Activity
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.data.result.StateResult
import com.jieli.bt.sdk.databinding.FragmentHistoryDeviceBinding
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.util.DeviceUtil

/**
 * @author zqjasonZhong
 * @since 2024/12/30
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 历史设备界面
 */
class HistoryDeviceFragment : BaseFragment() {

    companion object {
        /**
         * 历史记录关键词
         */
        const val KEY_HISTORY = "history"


        fun newInstance() = HistoryDeviceFragment()
    }

    private lateinit var viewModel: HistoryDeviceViewModel
    private lateinit var binding: FragmentHistoryDeviceBinding


    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentHistoryDeviceBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    @Suppress("DEPRECATION")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val historyRecord = arguments?.getParcelable<HistoryBluetoothDevice>(KEY_HISTORY)
        if (null == historyRecord) {
            requireActivity().finish()
            return
        }
        viewModel = ViewModelProvider(
            this,
            HistoryDeviceViewModel.Factory(historyRecord)
        )[HistoryDeviceViewModel::class.java]

        initUI()
        addObserver()
    }

    private fun initUI() {
        binding.viewTopBar.btnLeft.setOnClickListener {
            requireActivity().finish()
        }
        binding.viewTopBar.tvTitle.text =
            DeviceUtil.getHistoryName(viewModel.historyDevice)

        binding.btnDeleteDevice.setOnClickListener {
            viewModel.removeHistory()
        }
    }

    private fun addObserver() {
        viewModel.deleteDeviceStateMLD.observe(viewLifecycleOwner) {
            when (it.state) {
                StateResult.STATE_WORKING -> {
                    showLoading(getString(R.string.device_removing))
                }

                StateResult.STATE_FINISH -> {
                    dismissLoading()
                    if (it.isSuccess()) {
                        requireActivity().setResult(Activity.RESULT_OK)
                        requireActivity().finish()
                    } else {
                        showTips(
                            CommonUtil.formatString(
                                "%s\n%s: %d, %s", getString(R.string.remove_device_failed),
                                getString(R.string.err_code), it.code, it.message
                            )
                        )
                    }
                }
            }
        }
    }
}