package com.jieli.bt.sdk.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.get
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.databinding.ActivityHomeBinding
import com.jieli.bt.sdk.ui.base.BaseActivity
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.device.DeviceFragment
import com.jieli.bt.sdk.ui.service.PiHomeService
import com.jieli.bt.sdk.ui.settings.SettingsFragment
import com.jieli.bt.sdk.util.ViewUtil
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.PermissionUtils
import permissions.dispatcher.RuntimePermissions
import kotlin.system.exitProcess

/**
 * @author zqjasonZhong
 * @since 2024/12/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 主Activity
 */
@RuntimePermissions
class HomeActivity : BaseActivity() {

    companion object {

        fun startForegroundService(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !PermissionUtils.hasSelfPermissions(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                )
            ) {
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (!PermissionUtils.hasSelfPermissions(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
                )
                        || !PermissionUtils.hasSelfPermissions(
                    context,
                    Manifest.permission.BLUETOOTH_SCAN
                ))
            ) {
                return
            }
            val intent = Intent(context, PiHomeService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private lateinit var binding: ActivityHomeBinding

    private val fragments = mutableListOf<BaseFragment>()

    override fun onCreate(savedInstanceState: Bundle?) {
        ViewUtil.setImmersiveStateBar(window, true)
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        JL_Log.i(
            TAG, "onCreate", CommonUtil.formatString(
                "App version : %s(%d)", ViewUtil.getAppVersionName(this),
                ViewUtil.getAppVersion(this)
            )
        )
        initUI()
        tryToStartForegroundService()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        super.onBackPressed()
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        exitProcess(0)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onRequestPermissionsResult(requestCode, grantResults)
    }


    @NeedsPermission(value = [Manifest.permission.POST_NOTIFICATIONS])
    fun requestPostNotificationsPermission() {
        dismissPermissionTipsDialog()
        startForegroundService(applicationContext)
    }

    @OnShowRationale(value = [Manifest.permission.POST_NOTIFICATIONS])
    fun onPostNotificationsPermissionShowRationale(request: PermissionRequest) {
        request.proceed()
    }

    @OnPermissionDenied(value = [Manifest.permission.POST_NOTIFICATIONS])
    fun onPostNotificationsPermissionDenied() {
        dismissPermissionTipsDialog()
    }

    private fun initUI() {
        fragments.add(DeviceFragment.newInstance())
        fragments.add(SettingsFragment.newInstance())

        binding.vp2Container.registerOnPageChangeCallback(object : OnPageChangeCallback() {
            override fun onPageScrollStateChanged(state: Int) {
                if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    binding.bnvBottom.selectedItemId =
                        binding.bnvBottom.menu[binding.vp2Container.currentItem].itemId
                }
            }
        })
        binding.vp2Container.isUserInputEnabled = false
        binding.vp2Container.adapter =
            ViewPagerAdapter(supportFragmentManager, lifecycle, fragments)

        binding.bnvBottom.itemIconTintList = null
        binding.bnvBottom.setOnItemSelectedListener {
            val index = when (it.itemId) {
                R.id.tab_settings -> 1
                else -> 0
            }
            binding.vp2Container.setCurrentItem(index, false)
            return@setOnItemSelectedListener true
        }
    }

    private fun tryToStartForegroundService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!PermissionUtils.hasSelfPermissions(
                    applicationContext,
                    Manifest.permission.POST_NOTIFICATIONS
                )
            ) {
                showPermissionTipsDialog(getString(R.string.tips_post_notifications_permission))
            }
            requestPostNotificationsPermissionWithPermissionCheck()
            return
        }
        startForegroundService(applicationContext)
    }

    private class ViewPagerAdapter(
        fragmentManager: FragmentManager, lifecycle: Lifecycle,
        private val fragments: MutableList<BaseFragment>
    ) :
        FragmentStateAdapter(fragmentManager, lifecycle) {
        override fun getItemCount(): Int = fragments.size

        override fun createFragment(position: Int): Fragment = fragments[position]
    }
}