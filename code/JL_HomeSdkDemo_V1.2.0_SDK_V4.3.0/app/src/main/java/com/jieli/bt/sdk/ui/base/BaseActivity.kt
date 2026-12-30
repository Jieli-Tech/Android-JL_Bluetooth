package com.jieli.bt.sdk.ui.base

import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.ui.widget.dialog.LoadingDialog
import com.jieli.bt.sdk.ui.widget.dialog.PermissionTipsDialog
import com.jieli.bt.sdk.util.ToastUtil

/**
 * @author zqjasonZhong
 * @since 2023/3/9
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 基类Activity
 */
abstract class BaseActivity : AppCompatActivity() {
    protected val TAG = javaClass.simpleName

    private var loadingDialog: LoadingDialog? = null

    private var permissionTipsDialog: PermissionTipsDialog? = null

    val isValid = !isFinishing && !isDestroyed

    override fun onDestroy() {
        super.onDestroy()
        dismissLoading()
        dismissPermissionTipsDialog()
    }

    fun replaceFragment(
        containerId: Int,
        fragmentName: String?,
        bundle: Bundle? = null,
        isReplace: Boolean = false
    ) {
        if (fragmentName.isNullOrEmpty()) return
        val fragment = supportFragmentManager.findFragmentByTag(fragmentName) ?: try {
            Class.forName(fragmentName).newInstance() as Fragment
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
        fragment?.let {
            val transaction = supportFragmentManager.beginTransaction()
            if (null != bundle) {
                it.arguments = bundle
            }
            if (isReplace) {
                //兼容Android 7.0以下，清除Fragment不完全的问题
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                    for (f in supportFragmentManager.fragments) {
                        transaction.remove(f)
                    }
                }
                transaction.replace(containerId, it)
            } else {
                for (f in supportFragmentManager.fragments) {
                    transaction.hide(f)
                }
                if (!it.isAdded) {
                    transaction.add(containerId, it, fragmentName)
                    transaction.addToBackStack(fragmentName)
                }
                transaction.show(it)
            }
            transaction.commitAllowingStateLoss()
        }
    }

    protected fun removeFragment(fragment: Fragment?) {
        fragment?.let {
            val transaction = supportFragmentManager.beginTransaction()
            transaction.remove(it)
            if (supportFragmentManager.fragments.size >= 2) {
                for ((index, f) in supportFragmentManager.fragments.withIndex()) {
                    if (index == supportFragmentManager.fragments.size - 1 || f == fragment) continue
                    transaction.hide(f)
                }
            }
            transaction.commitAllowingStateLoss()
        }
    }

    protected fun showLoading(content: String? = null) {
        if (loadingDialog != null) {
            dismissLoading()
        }
        if (null == content) {
            LoadingDialog.Builder().build().also {
                loadingDialog = it
                it.show(supportFragmentManager, LoadingDialog::class.java.simpleName)
            }
            return
        }
        LoadingDialog.Builder().text(content).build().also {
            loadingDialog = it
            it.show(supportFragmentManager, LoadingDialog::class.java.simpleName)
        }
    }

    protected fun dismissLoading() {
        if (null != loadingDialog) {
            if (loadingDialog!!.isShow) {
                loadingDialog!!.dismiss()
            }
            loadingDialog = null
        }
    }

    protected fun showPermissionTipsDialog(content: String) {
        dismissPermissionTipsDialog()
        PermissionTipsDialog.Builder().tips(content)
            .build().also {
                permissionTipsDialog = it
                it.show(supportFragmentManager, PermissionTipsDialog::class.java.simpleName)
            }
    }

    protected fun dismissPermissionTipsDialog() {
        permissionTipsDialog?.let {
            if (it.isShow) {
                it.dismiss()
            }
        }
        permissionTipsDialog = null
    }

    protected fun showTips(tips: String) {
        if (tips.isEmpty()) return
        ToastUtil.showTips(this, tips)
        JL_Log.d(TAG, tips)
    }
}