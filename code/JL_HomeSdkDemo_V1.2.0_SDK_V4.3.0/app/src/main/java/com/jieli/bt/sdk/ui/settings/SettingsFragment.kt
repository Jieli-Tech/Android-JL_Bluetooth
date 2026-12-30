package com.jieli.bt.sdk.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.databinding.FragmentSettingsBinding
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.common.CommonActivity
import com.jieli.bt.sdk.ui.settings.log.LogFileFragment
import com.jieli.bt.sdk.util.ViewUtil
import com.jieli.bt.sdk.util.gone
import com.jieli.bt.sdk.util.show

/**
 * @author zqjasonZhong
 * @since 2024/12/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 设置页面
 */
class SettingsFragment : BaseFragment() {

    companion object {
        fun newInstance() = SettingsFragment()
    }

    private lateinit var binding: FragmentSettingsBinding
    private lateinit var viewModel: SettingsViewModel


    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentSettingsBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[SettingsViewModel::class.java]
        initUI()
    }

    private fun initUI() {
        binding.viewTopBar.tvTitle.text = getString(R.string.tab_settings)

        val appVersionStr = CommonUtil.formatString(
            "%s(%d)", ViewUtil.getAppVersionName(requireContext()),
            ViewUtil.getAppVersion(requireContext())
        )
        ViewUtil.updateSettingText(
            binding.viewAppVersion,
            getString(R.string.app_version),
            appVersionStr
        )
        val libBtVersionStr = CommonUtil.formatString(
            "%s(%d)", Constants.getLibVersionName(),
            Constants.getLibVersionCode()
        )
        ViewUtil.updateSettingText(
            binding.viewLibBluetoothVersion,
            getString(R.string.lib_bt_version),
            libBtVersionStr
        )

        binding.viewLogcatPath.root.apply {
            if (JL_Log.isLog()) {
                binding.tvLogcatInfo.show()
                show()
                val logcatPath =
                    JL_Log.getSaveLogPath(requireContext()).replace("/storage/emulated/0", "")
                ViewUtil.updateSettingText(
                    binding.viewLogcatPath,
                    getString(R.string.logcat_save_path),
                    logcatPath, true
                )
            } else {
                binding.tvLogcatInfo.gone()
                gone()
            }
            setOnClickListener {
                //进入日志处理界面
                CommonActivity.startCommonActivity(
                    requireContext(),
                    LogFileFragment::class.java.canonicalName
                )
            }
        }

        binding.swEnableTranslationDataTest.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setEnableTranslationDataTest(isChecked)
        }

        binding.swEnableAutoSendData.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setEnableAutoSendData(isChecked)
        }
        binding.swEnableCallRecordOutputStereo.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setEnableCallRecordOutputStereo(isChecked)
        }

        binding.swSaveTranslationAudio.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setSaveTranslationAudio(isChecked)
        }

        binding.swEnableTranslationDataTest.isChecked = viewModel.isUseTranslationDataTest()
        binding.swEnableAutoSendData.isChecked = viewModel.isEnableAutoSendData()
        binding.swEnableCallRecordOutputStereo.isChecked = viewModel.isEnableCallRecordOutputStereo()
        binding.swSaveTranslationAudio.isChecked = viewModel.isSaveTranslationAudio()
    }
}