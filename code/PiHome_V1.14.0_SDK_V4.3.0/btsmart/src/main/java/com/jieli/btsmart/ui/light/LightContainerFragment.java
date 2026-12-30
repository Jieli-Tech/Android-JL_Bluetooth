package com.jieli.btsmart.ui.light;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.tabs.TabLayout;
import com.jieli.bluetooth.bean.device.light.LightControlInfo;
import com.jieli.btsmart.R;
import com.jieli.btsmart.databinding.FragmentLightContainerBinding;
import com.jieli.btsmart.ui.settings.device.DeviceControlFragment;
import com.jieli.btsmart.util.JLShakeItManager;

import java.util.ArrayList;
import java.util.List;


/**
 * @author : chensenhua
 * @e-mail : chensenhua@zh-jieli.com
 * @date : 2020/6/29 1:56 PM
 * @desc : 灯光功能的容器view
 */
public class LightContainerFragment extends DeviceControlFragment {

    private final JLShakeItManager mShakeItManager = JLShakeItManager.getInstance();
    private final List<Integer> mLightModes = new ArrayList<>();
    private final List<Fragment> mFragments = new ArrayList<>();
    private LightContainerViewModel mViewModel;
    private FragmentLightContainerBinding mBinding;

    public static LightContainerFragment newInstance() {
        Bundle args = new Bundle();
        LightContainerFragment fragment = new LightContainerFragment();
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mShakeItManager.setShakeItMode(JLShakeItManager.SHAKE_IT_MODE_CUT_LIGHT_COLOR);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        mBinding = FragmentLightContainerBinding.inflate(inflater, container, false);
        return mBinding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mViewModel = new ViewModelProvider(this).get(LightContainerViewModel.class);
        initUI();
        addObserver();
    }

    @Override
    public void onDestroyView() {
        mShakeItManager.setShakeItMode(JLShakeItManager.SHAKE_IT_MODE_CUT_SONG);
        mBinding = null;
        super.onDestroyView();
    }

    private void initUI() {
        //隐藏顶部导航栏
        hideTopBar();
        mBinding.ibContentBack.setOnClickListener(v -> finish());
        mBinding.tlLight.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                mBinding.vp2Light.setCurrentItem(tab.getPosition(), false);
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {

            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
                mBinding.vp2Light.setCurrentItem(tab.getPosition(), false);
            }
        });
        mBinding.vp2Light.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
                super.onPageScrolled(position, positionOffset, positionOffsetPixels);
                mBinding.tlLight.setScrollPosition(position, positionOffset, true);
            }

            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);
                mBinding.tlLight.setScrollPosition(position, 0, true);
            }
        });
        mBinding.swLight.setOnCheckedChangeListener((buttonView, isChecked) -> {
            int result = mViewModel.setLightSwitch(isChecked);
            if (result == LightContainerViewModel.RESULT_DISCONNECTED) {
                mBinding.swLight.setChecked(false);
                return;
            }
            if (result == LightContainerViewModel.RESULT_SUCCESS) {
                mBinding.blViewpager2.setIsIntercept(!isChecked);
            }
        });
        mBinding.blViewpager2.setOnClickListener(v -> {
            if (mBinding.blViewpager2.isIntercept()) {
                showTips(R.string.light_tip_open_switch);
            }
        });
    }

    private void addObserver() {
        mViewModel.supportedModesMLD.observe(getViewLifecycleOwner(), this::setupLightTabs);
        mViewModel.lightControlInfoMLD.observe(getViewLifecycleOwner(), this::updateLightControlInfo);
        mViewModel.deviceDisconnectMLD.observe(getViewLifecycleOwner(), disconnect -> {
            if (Boolean.TRUE.equals(disconnect)) finish();
        });
    }

    private void setupLightTabs(List<Integer> modes) {
        if (null == modes || modes.isEmpty()) return;
        if (mLightModes.equals(modes) && !mFragments.isEmpty()) return;
        mLightModes.clear();
        mFragments.clear();
        for (Integer mode : modes) {
            Fragment fragment = null;
            switch (mode) {
                case LightControlInfo.LIGHT_MODE_COLOURFUL:
                    fragment = LightControlFragment.newInstance();
                    break;
                case LightControlInfo.LIGHT_MODE_TWINKLE:
                    fragment = LightColorTemperatureFragment.newInstance();
                    break;
                case LightControlInfo.LIGHT_MODE_SCENE:
                    fragment = LightSceneFragment.newInstance();
                    break;
                default:
                    break;
            }
            if (null == fragment) continue;
            mLightModes.add(mode);
            mFragments.add(fragment);
        }
        mBinding.tlLight.removeAllTabs();
        for (int i = 0; i < mLightModes.size(); i++) {
            TabLayout.Tab tab = mBinding.tlLight.newTab().setText(getLightModeTitle(mLightModes.get(i)));
            tab.setTag(mFragments.get(i));
            mBinding.tlLight.addTab(tab);
        }
        mBinding.vp2Light.setAdapter(new FragmentStateAdapter(this) {
            @NonNull
            @Override
            public Fragment createFragment(int position) {
                return mFragments.get(position);
            }

            @Override
            public int getItemCount() {
                return mFragments.size();
            }
        });
    }

    private int getLightModeTitle(int lightMode) {
        switch (lightMode) {
            case LightControlInfo.LIGHT_MODE_COLOURFUL:
                return R.string.light_coloured_lights;
            case LightControlInfo.LIGHT_MODE_TWINKLE:
                return R.string.light_twinkle;
            case LightControlInfo.LIGHT_MODE_SCENE:
                return R.string.light_scene;
            default:
                return R.string.multi_media_light_settings;
        }
    }

    private int getLightModePosition(int lightMode) {
        final int position = mLightModes.indexOf(lightMode);
        return Math.max(position, 0);
    }

    private void updateLightControlInfo(LightControlInfo lightControlInfo) {
        if (null == lightControlInfo) return;
        int switchState = lightControlInfo.getSwitchState();
        mBinding.swLight.setChecked(0 != switchState);
        mBinding.blViewpager2.setIsIntercept(0 == switchState);
        mBinding.vp2Light.setCurrentItem(getLightModePosition(lightControlInfo.getLightMode()), false);
    }
}
