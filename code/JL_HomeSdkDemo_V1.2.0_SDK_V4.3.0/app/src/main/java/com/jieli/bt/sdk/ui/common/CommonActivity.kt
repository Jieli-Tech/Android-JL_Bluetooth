package com.jieli.bt.sdk.ui.common

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AppCompatDelegate
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.databinding.ActivityCommonBinding
import com.jieli.bt.sdk.ui.base.BaseActivity
import com.jieli.bt.sdk.util.ViewUtil

/**
 * @author zqjasonZhong
 * @since 2024/12/27
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 通用界面
 */
class CommonActivity : BaseActivity() {
    companion object {
        const val KEY_CLASS_PATH = "class_path"
        const val KEY_BUNDLE = "bundle"

        private const val MIN_START_ACTIVITY_INTERVAL = 500L
        private val fastClickLimit = HashMap<String, Long>()

        fun startCommonActivity(
            context: Context,
            fragmentClazzPath: String?,
            bundle: Bundle? = null,
            launcher: ActivityResultLauncher<Intent>? = null
        ) {
            if (null == fragmentClazzPath) return
            if (fastStart(fragmentClazzPath)) return
            val intent = Intent(context, CommonActivity::class.java).also {
                it.putExtra(KEY_CLASS_PATH, fragmentClazzPath)
                bundle?.let { data ->
                    it.putExtra(KEY_BUNDLE, data)
                }
            }
            if (null == launcher) {
                context.startActivity(intent)
            } else {
                launcher.launch(intent)
            }
        }

        private fun fastStart(fragmentClazzPath: String): Boolean {
            val startTime = fastClickLimit[fragmentClazzPath]
            val currentTime = System.currentTimeMillis()
            if (null == startTime) {
                fastClickLimit[fragmentClazzPath] = currentTime
                return false
            }
            if (currentTime - startTime < MIN_START_ACTIVITY_INTERVAL) {
                return true
            }
            fastClickLimit[fragmentClazzPath] = currentTime
            return false
        }
    }

    private lateinit var binding: ActivityCommonBinding
    private var fragmentClazzPath: String? = null
    var customExit: (() -> Boolean)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ViewUtil.setImmersiveStateBar(window, true)
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)
        binding = ActivityCommonBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val fragmentClazzPath = intent?.getStringExtra(KEY_CLASS_PATH)
        if (null == fragmentClazzPath) {
            finish()
            return
        }
        val bundle = intent?.getBundleExtra(KEY_BUNDLE)
        this.fragmentClazzPath = fragmentClazzPath
        replaceFragment(R.id.main, fragmentClazzPath, bundle, isReplace = true)
    }

    override fun onDestroy() {
        super.onDestroy()
        fragmentClazzPath?.let {
            fastClickLimit.remove(it)
        }
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        customExit?.let { method ->
            if (method()) {
                return
            }
        }
        super.onBackPressed()
    }
}