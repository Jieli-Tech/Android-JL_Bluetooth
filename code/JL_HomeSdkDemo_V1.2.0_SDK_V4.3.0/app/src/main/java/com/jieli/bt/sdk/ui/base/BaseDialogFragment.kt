package com.jieli.bt.sdk.ui.base

import android.content.DialogInterface
import android.util.DisplayMetrics
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.util.ToastUtil

/**
 * @author zqjasonZhong
 * @since 2023/3/9
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 基类DialogFragment
 */
abstract class BaseDialogFragment : DialogFragment() {
    protected var TAG = javaClass.simpleName

    var isShow = false
        private set

    override fun show(manager: FragmentManager, tag: String?) {
//        super.show(manager, tag);
        isShow = true
        val ft = manager.beginTransaction()
        ft.add(this, tag)
        ft.commitAllowingStateLoss()
    }

    override fun onResume() {
        isShow = true
        super.onResume()
    }

    override fun dismiss() {
        isShow = false
        super.dismissAllowingStateLoss()
    }

    override fun onDismiss(dialog: DialogInterface) {
        isShow = false
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        isShow = false
        super.onDestroyView()
    }

    val screenWidth: Int
        get() {
            val displayMetrics = displayMetrics
            return displayMetrics?.widthPixels ?: 0
        }

    val screenHeight: Int
        get() {
            val displayMetrics = displayMetrics
            return displayMetrics?.heightPixels ?: 0
        }

    protected fun showTips(tips: String) {
        if (tips.isEmpty()) return
        ToastUtil.showTips(requireContext(), tips)
        JL_Log.i(TAG, tips)
    }

    private val displayMetrics: DisplayMetrics?
        get() {
            if (context == null) return null
            return if (requireContext().resources == null) null else requireContext().resources.displayMetrics
        }
}