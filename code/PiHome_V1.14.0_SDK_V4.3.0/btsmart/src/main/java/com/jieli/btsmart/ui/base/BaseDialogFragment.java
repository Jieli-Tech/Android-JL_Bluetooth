package com.jieli.btsmart.ui.base;

import android.content.DialogInterface;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.ui.widget.dialog.PermissionTipsDialog;
import com.jieli.btsmart.util.AppUtil;
import com.jieli.btsmart.util.DialogSizeUtil;
import com.jieli.component.utils.ToastUtil;

/**
 * DialogFragment基类
 *
 * @author zqjasonZhong
 * @date 2019/4/20
 */
public abstract class BaseDialogFragment extends DialogFragment {
    protected String TAG = getClass().getSimpleName();
    private boolean isShow = false;

    private PermissionTipsDialog permissionTipsDialog;

    public boolean isShow() {
        return isShow;
    }

    @Override
    public void show(FragmentManager manager, String tag) {
//        super.show(manager, tag);
        setShow(true);
        FragmentTransaction ft = manager.beginTransaction();
        ft.add(this, tag);
        ft.commitAllowingStateLoss();
    }

    @Override
    public void onResume() {
        setShow(true);
        super.onResume();
    }

    @Override
    public void dismiss() {
        setShow(false);
        super.dismissAllowingStateLoss();
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        setShow(false);
        super.onDismiss(dialog);
    }

    @Override
    public void onDestroyView() {
        setShow(false);
        super.onDestroyView();
    }

    protected void showTips(String tips) {
        ToastUtil.showToastLong(tips);
        JL_Log.d(TAG, tips);
    }

    protected void showTips(String format, Object... args) {
        showTips(AppUtil.formatString(format, args));
    }

    protected void showPermissionTipsDialog(String tips) {
        if (!isAdded() || isDetached()) return;
        if (null == permissionTipsDialog) {
            permissionTipsDialog = new PermissionTipsDialog.Builder()
                    .tips(tips)
                    .build();
        }
        if (!permissionTipsDialog.isShow()) {
            permissionTipsDialog.show(getChildFragmentManager(), PermissionTipsDialog.class.getSimpleName());
        }
    }

    protected void disPermissionTipsDialog() {
        if (!isAdded() || isDetached() || null == permissionTipsDialog) return;
        if (permissionTipsDialog.isShow()) {
            permissionTipsDialog.dismiss();
        }
        permissionTipsDialog = null;
    }

    private void setShow(boolean isShow) {
        this.isShow = isShow;
        if (!isShow) {
            disPermissionTipsDialog();
        }
    }

    public int getScreenWidth() {
        DisplayMetrics displayMetrics = getDisplayMetrics();
        return displayMetrics == null ? 0 : displayMetrics.widthPixels;
    }

    public int getScreenHeight() {
        DisplayMetrics displayMetrics = getDisplayMetrics();
        return displayMetrics == null ? 0 : displayMetrics.heightPixels;
    }

    /**
     * 对话框最大宽度(像素)
     * <p>
     * 平板/折叠屏展开时按屏宽比例算出的宽度会被拉伸, 用此值限制上限; 0表示不限制。
     * </p>
     */
    protected int getDialogMaxWidth() {
        return DialogSizeUtil.getDialogMaxWidth(getContext());
    }

    /**
     * 把已算好的对话框宽度限制在最大宽度以内
     *
     * @param width int 期望宽度(像素)
     * @return int 限制后的宽度(像素)
     */
    protected int clampDialogWidth(int width) {
        return DialogSizeUtil.clampDialogWidth(getContext(), width);
    }

    /**
     * 按屏宽比例计算对话框宽度, 并在宽屏设备上限制最大值
     *
     * @param rate float 屏宽比例(0.0~1.0)
     * @return int 对话框宽度(像素)
     */
    protected int dialogWidth(float rate) {
        final int width = getScreenWidth();
        if (width <= 0) return WindowManager.LayoutParams.WRAP_CONTENT;
        return clampDialogWidth((int) (rate * width));
    }

    private DisplayMetrics getDisplayMetrics() {
        if (getContext() == null) return null;
        if (getContext().getResources() == null) return null;
        return getContext().getResources().getDisplayMetrics();
    }
}
