package com.jieli.btsmart.ui.base;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.res.Configuration;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.OnApplyWindowInsetsListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.R;
import com.jieli.btsmart.util.AppUtil;
import com.jieli.component.utils.SystemUtil;
import com.jieli.component.utils.ToastUtil;

/**
 * @author : chensenhua
 * @e-mail : chensenhua@zh-jieli.com
 * @date : 2020/8/11 7:44 PM
 * @desc :
 */
public abstract class BaseActivity extends AppCompatActivity {
    protected String TAG = getClass().getSimpleName();
    private CustomBackPress mCustomBackPress;

    /**
     * 系统返回回调。
     * Android 13+开启预测性返回后，系统返回走OnBackPressedDispatcher，不再调用Activity#onBackPressed，
     * 导致自定义返回拦截（{@link #getCustomBackPress()}）等子类重写逻辑失效。
     */
    private final OnBackPressedCallback mBackPressedCallback = new OnBackPressedCallback(true) {
        @Override
        public void handleOnBackPressed() {
            onBackPressed();
        }
    };

    public BaseActivity() {
        // Android 13及以上开启预测性返回后，系统返回走OnBackPressedDispatcher，不再调用Activity#onBackPressed，
        // 这里把新路径桥接回旧流程；低版本系统仍直接调用onBackPressed，无需注册。
        // 构造阶段注册早于FragmentManager注册的回调，保证返回时Fragment回退栈优先消费
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackPressedDispatcher().addCallback(this, mBackPressedCallback);
        }
    }

    @SuppressLint("MissingSuperCall")
    @Override
    public void onBackPressed() {
        if (mCustomBackPress != null && mCustomBackPress.onBack()) {
            return;
        }
        setResult(Activity.RESULT_OK);
        finish();
    }

    public boolean isInvalid() {
        return isFinishing() || isDestroyed();
    }

    public CustomBackPress getCustomBackPress() {
        return mCustomBackPress;
    }

    public void setCustomBackPress(CustomBackPress customBackPress) {
        mCustomBackPress = customBackPress;
    }

    /**
     * 切换fragment(不带tag)
     *
     * @param containerId layout id
     * @param fragment    target fragment
     */
    public void changeFragment(int containerId, Fragment fragment) {
        changeFragment(containerId, fragment, null);
    }

    /**
     * 切换fragment
     *
     * @param containerId layout id
     * @param fragment    fragment
     * @param fragmentTag fragment tag
     */

    public void changeFragment(int containerId, Fragment fragment, String fragmentTag) {
        changeFragment(containerId, fragment, fragmentTag, true);
    }

    /**
     * 切换fragment
     *
     * @param containerId  layout id
     * @param fragment     fragment
     * @param fragmentTag  fragment tag
     * @param addBackStack 是否加入Fragment回退栈
     *                     <p>
     *                     注意：Android 13及以上开启预测性返回后，系统返回会先由FragmentManager中已使能的
     *                     返回回调消费，只回退事务而不结束Activity。单页容器（CommonActivity/ContentActivity）
     *                     若加入回退栈，手势返回会把唯一的fragment移除、只留下空白容器，这类容器必须传false。
     */
    public void changeFragment(int containerId, Fragment fragment, String fragmentTag, boolean addBackStack) {
        if (fragment != null && !isFinishing()) {
            Fragment origin = getSupportFragmentManager().findFragmentById(containerId);
            changeFragment(containerId, origin, fragment, fragmentTag, addBackStack);
        }
    }

    /**
     * 切换fragment
     *
     * @param containerId layout id
     * @param origin      fragment
     * @param target      fragment
     * @param fragmentTag fragment tag
     */
    public void changeFragment(int containerId, Fragment origin, Fragment target, String fragmentTag) {
        changeFragment(containerId, origin, target, fragmentTag, true);
    }

    /**
     * 切换fragment
     *
     * @param containerId  layout id
     * @param origin       fragment
     * @param target       fragment
     * @param fragmentTag  fragment tag
     * @param addBackStack 是否加入Fragment回退栈，说明见{@link #changeFragment(int, Fragment, String, boolean)}
     */
    public void changeFragment(int containerId, Fragment origin, Fragment target, String fragmentTag, boolean addBackStack) {
        if (target != null && !isFinishing()) {
            FragmentManager fragmentManager = getSupportFragmentManager();
            FragmentTransaction fragmentTransaction = fragmentManager.beginTransaction();
            if (!target.isAdded()) {
                if (!TextUtils.isEmpty(fragmentTag)) {
                    fragmentTransaction.add(containerId, target, fragmentTag);
                } else {
                    fragmentTransaction.add(containerId, target);
                }
            }
            if (origin != null) {
                fragmentTransaction.hide(origin);
            }
            if (addBackStack) {
                fragmentTransaction.addToBackStack(null);
            }
            fragmentTransaction.show(target);
            fragmentTransaction.commitAllowingStateLoss();
        }
    }

    public void setWindowStatus() {
        setWindowStatus(R.id.main);
    }

    public void setWindowStatus(int id) {
        final View root = findViewById(id);
        if (null == root) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            SystemUtil.setImmersiveStateBar(getWindow(), true);
        } else {
            // 已启用EdgeToEdge, 这里只做“内容避让系统栏”:
            // 1) 关闭fitsSystemWindows, 避免XML与监听器双重叠加
            // 2) 基于View初始padding累加, 不覆盖布局自身padding
            // 3) 使用systemBars(含导航栏/状态栏), 只加状态栏会导致底部被导航栏遮挡
            root.setFitsSystemWindows(false);
            final int initialLeft = root.getPaddingLeft();
            final int initialTop = root.getPaddingTop();
            final int initialRight = root.getPaddingRight();
            final int initialBottom = root.getPaddingBottom();
            ViewCompat.setOnApplyWindowInsetsListener(root, new OnApplyWindowInsetsListener() {
                @Override
                public @NonNull WindowInsetsCompat onApplyWindowInsets(@NonNull View v, @NonNull WindowInsetsCompat insets) {
                    Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                    v.setPadding(initialLeft + systemBars.left, initialTop + systemBars.top,
                            initialRight + systemBars.right, initialBottom + systemBars.bottom);
                    return insets;
                }
            });
            ViewCompat.requestApplyInsets(root);
        }
    }

    @Override
    public void onContentChanged() {
        super.onContentChanged();
        applyContentMaxWidth();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyContentMaxWidth();
    }

    /**
     * 是否支持大屏内容最大宽度
     * <p>
     * 默认不支持: 相机/裁剪/启动页等全屏或全宽页面保持原样。
     * 内容页(ContentActivity/CommonActivity)覆盖返回true。
     * </p>
     */
    protected boolean isSupportContentMaxWidth() {
        return false;
    }

    /**
     * 大屏内容最大宽度
     * <p>
     * Android 17在sw>=600dp设备上会忽略screenOrientation, 手机竖屏布局会被拉伸到大屏/横屏。
     * 这里把Activity内容根限制在content_max_width并水平居中, 属于轻量适配, 不改变布局层级和ID。
     * </p>
     */
    private void applyContentMaxWidth() {
        if (!isSupportContentMaxWidth()) return;
        final ViewGroup content = findViewById(android.R.id.content);
        if (null == content || content.getChildCount() == 0) return;
        final View child = content.getChildAt(0);
        if (null == child || !(child.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
        final FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) child.getLayoutParams();
        final int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        if (screenWidthDp < 600) {
            if (params.width != ViewGroup.LayoutParams.MATCH_PARENT || params.gravity != Gravity.NO_GRAVITY) {
                params.width = ViewGroup.LayoutParams.MATCH_PARENT;
                params.gravity = Gravity.NO_GRAVITY;
                child.setLayoutParams(params);
            }
            return;
        }
        final int maxWidth = getResources().getDimensionPixelSize(R.dimen.content_max_width);
        if (maxWidth <= 0) return;
        final int screenWidth = getResources().getDisplayMetrics().widthPixels;
        final int targetWidth = Math.min(screenWidth, maxWidth);
        if (params.width != targetWidth || params.gravity != Gravity.CENTER_HORIZONTAL) {
            params.width = targetWidth;
            params.gravity = Gravity.CENTER_HORIZONTAL;
            child.setLayoutParams(params);
        }
    }

    protected void showTips(String tips) {
        ToastUtil.showToastLong(tips);
        JL_Log.d(TAG, tips);
    }

    protected void showTips(String format, Object... args) {
        showTips(AppUtil.formatString(format, args));
    }

    public interface CustomBackPress {

        boolean onBack();
    }
}
