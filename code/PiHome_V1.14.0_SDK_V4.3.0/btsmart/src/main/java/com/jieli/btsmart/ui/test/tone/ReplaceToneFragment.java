package com.jieli.btsmart.ui.test.tone;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.jieli.bluetooth.bean.tone.ToneBlockInfo;
import com.jieli.bluetooth.bean.tone.ToneInfo;
import com.jieli.bluetooth.constant.StateCode;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.R;
import com.jieli.btsmart.constant.SConstant;
import com.jieli.btsmart.data.model.basic.OpResult;
import com.jieli.btsmart.data.model.basic.StateResult;
import com.jieli.btsmart.databinding.FragmentReplaceToneBinding;
import com.jieli.btsmart.ui.base.BaseActivity;
import com.jieli.btsmart.ui.settings.device.DeviceControlFragment;
import com.jieli.btsmart.ui.widget.dialog.SelectFileDialog;
import com.jieli.component.utils.FileUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * ReplaceToneFragment
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 替换提示音文件界面
 * @since 2024/1/25
 */
public class ReplaceToneFragment extends DeviceControlFragment {

    private FragmentReplaceToneBinding mBinding;
    private ReplaceToneViewModel mViewModel;
    private ToneFileAdapter mAdapter;

    public static ReplaceToneFragment newInstance() {
        return new ReplaceToneFragment();
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        mBinding = FragmentReplaceToneBinding.inflate(inflater, container, false);
        return mBinding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mViewModel = new ViewModelProvider(this).get(ReplaceToneViewModel.class);
        initUI();
        addObserver();
        mViewModel.syncResource(requireContext().getApplicationContext());
    }

    private void initUI() {
        ((BaseActivity) requireActivity()).setCustomBackPress(() -> {
            if (mViewModel.isReplacing()) {
                showTips(getString(R.string.replacing_tips));
                return true;
            }
            return false;
        });

        mBinding.tvToneBlockInfo.setText(getString(R.string.initializing));

        mBinding.btnReplaceTone.setEnabled(false);
        mBinding.btnReplaceTone.setBackgroundResource(R.drawable.bg_btn_gray_24_shape);
        mBinding.btnReplaceTone.setOnClickListener(v -> tryToReplaceTone());

        mAdapter = new ToneFileAdapter();
        mAdapter.setOnItemChildClickListener((adapter, view, position) -> {
            ToneFile toneFile = mAdapter.getItem(position);
            if (null == toneFile) return;
            showSelectFileDialog(position);
        });
        mBinding.rvToneList.setLayoutManager(new LinearLayoutManager(requireContext()));
        mBinding.rvToneList.setAdapter(mAdapter);
    }

    private void addObserver() {
        mViewModel.deviceConnectionMLD.observe(getViewLifecycleOwner(), connection -> {
            if (connection.getStatus() != StateCode.CONNECTION_OK) {
                finish();
            }
        });
        mViewModel.initMLD.observe(getViewLifecycleOwner(), this::updateInitState);
        mViewModel.syncResMLD.observe(getViewLifecycleOwner(), result -> {
            if (result.getState() == StateResult.STATE_WORKING) {
                showLoadingDialog(getString(R.string.sync_resources));
                return;
            }
            dismissLoadingDialog();
            if (result.getState() == StateResult.STATE_FINISH) {
                if (result.isSuccess()) {
                    showTips(getString(R.string.sync_res_success));
                } else {
                    JL_Log.w(TAG, CommonUtil.formatString("Failed to sync resource. code = %d, %s",
                            result.getCode(), result.getMessage()));
                    showTips(getString(R.string.sync_res_failure));
                }
            }
        });
        mViewModel.toneBlockInfoMLD.observe(getViewLifecycleOwner(), infoResult -> {
            dismissLoadingDialog();
            if (infoResult.isSuccess()) {
                updateBlockInfo(infoResult.getData());
                return;
            }
            mBinding.groupBlockInfo.setVisibility(View.GONE);
            JL_Log.w(TAG, CommonUtil.formatString("Failed to request tone block info. code = %d, %s.",
                    infoResult.getCode(), infoResult.getMessage()));
            showTips(getString(R.string.request_block_info_failure));
        });
        mViewModel.replaceStateMLD.observe(getViewLifecycleOwner(), state -> {
            if (state.getState() == StateResult.STATE_WORKING) {
                showLoadingDialog(getString(R.string.replacing));
                return;
            }
            dismissLoadingDialog();
            if (state.getState() == StateResult.STATE_FINISH) {
                if (state.isSuccess()) {
                    showTips(getString(R.string.replace_tone_success));
                    return;
                }
                JL_Log.w(TAG, CommonUtil.formatString("Replacement file failed. code = %d, %s.",
                        state.getCode(), state.getMessage()));
                showTips(getString(R.string.replace_tone_failure));
            }
        });
    }

    private void updateInitState(@NonNull OpResult<Boolean> result) {
        if (result.isSuccess()) {
            final boolean isInit = result.getData();
            if (isInit) {
                showLoadingDialog(getString(R.string.sync_resources));
                mViewModel.readToneBlockInfo();
            }
            mBinding.btnReplaceTone.setEnabled(isInit);
            mBinding.btnReplaceTone.setBackgroundResource(isInit ? R.drawable.bg_btn_purple_gray_24_selector : R.drawable.bg_btn_gray_24_shape);
            mBinding.tvToneBlockInfo.setText(isInit ? getString(R.string.tone_block_info) : getString(R.string.not_support_function));
            return;
        }
        JL_Log.w(TAG, CommonUtil.formatString("Initialization failed. code = %d, %s", result.getCode(), result.getMessage()));
        mBinding.btnReplaceTone.setEnabled(false);
        mBinding.btnReplaceTone.setBackgroundResource(R.drawable.bg_btn_gray_24_shape);
        mBinding.tvToneBlockInfo.setText(getString(R.string.init_failed));
    }

    private void updateBlockInfo(ToneBlockInfo info) {
        mBinding.groupBlockInfo.setVisibility(null == info ? View.GONE : View.VISIBLE);
        if (null == info) return;
        mBinding.tvFileName.setText(CommonUtil.formatString("%s: %s", getString(R.string.file_name), info.getFileName()));
        mBinding.tvBlockSize.setText(CommonUtil.formatString("%s: %d Bytes", getString(R.string.block_size), info.getBlockSize()));
        mBinding.tvMaxNum.setText(CommonUtil.formatString("%s: %d", getString(R.string.tone_max_num), info.getMaxNum()));

        List<ToneFile> list = new ArrayList<>();
        final List<ToneInfo> tones = info.getTones();
        if (null != tones) {
            for (ToneInfo toneInfo : tones) {
                JL_Log.d(TAG, "updateBlockInfo", "" + toneInfo);
                list.add(new ToneFile(toneInfo.getIndex(), toneInfo.getName(), toneInfo.getNickname()));
            }
        }
        mAdapter.setList(list);
    }

    private void tryToReplaceTone() {
        ToneBlockInfo blockInfo = mViewModel.getToneBlockInfo();
        if (null == blockInfo) {
            showTips(getString(R.string.missing_block_info));
            return;
        }
        List<ToneFile> list = mAdapter.getSelectedToneList();
        final int toneSize = blockInfo.getTones() == null ? 0 : blockInfo.getTones().size();
        if (toneSize == 0 || list.size() != toneSize) {
            showTips(getString(R.string.select_tone_not_enough_tips, list.size(), toneSize));
            return;
        }
        mViewModel.replaceToneFile(list, mBinding.cbReboot.isChecked());
    }

    private void showSelectFileDialog(int position) {
        String dirPath = FileUtil.createFilePath(requireContext(), SConstant.DIR_TONE);
        new SelectFileDialog.Builder().setDirPath(dirPath)
                .setTitle(getString(R.string.select_tone))
                .setCallback((dialog, file) -> {
                    ToneFile toneFile = mAdapter.getItem(position);
                    if (null != toneFile) {
                        toneFile.setFile(file);
                        mAdapter.notifyItemChanged(position);
                    }
                }).build().show(getChildFragmentManager(), SelectFileDialog.class.getSimpleName());
    }
}