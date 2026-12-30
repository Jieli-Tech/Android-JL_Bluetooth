package com.jieli.bt.sdk.ui.function.tanslation

import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.tabs.TabLayout
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bt.sdk.R
import com.jieli.bt.sdk.databinding.FragmentTranslationFileBinding
import com.jieli.bt.sdk.ui.base.BaseFragment
import com.jieli.bt.sdk.ui.widget.dialog.TipsDialog
import com.jieli.bt.sdk.util.FileUtil
import com.jieli.bt.sdk.util.gone
import com.jieli.bt.sdk.util.show
import java.io.IOException

/**
 * @author zqjasonZhong
 * @since 2026/11/24
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译文件管理页面
 *
 * 分Tab展示录音文件夹与翻译文件夹下的WAV文件，
 * 点击列表项或底部播放器按钮可播放/暂停，底部播放器支持拖动进度。
 */
class TranslationFileFragment : BaseFragment() {

    companion object {

        /**
         * 播放进度刷新间隔(ms)
         */
        private const val PROGRESS_REFRESH_INTERVAL = 200L

        fun newInstance() = TranslationFileFragment()
    }

    private lateinit var binding: FragmentTranslationFileBinding
    private lateinit var viewModel: TranslationFileViewModel
    private lateinit var adapter: TranslationFileAdapter

    /**
     * 当前播放器
     */
    private var mediaPlayer: MediaPlayer? = null

    /**
     * 当前选中的文件
     */
    private var currentItem: TranslationFileItem? = null

    /**
     * 播放器是否已准备完成
     */
    private var isPrepared = false

    /**
     * 当前展示的Tab
     *
     * 删除文件后按当前Tab刷新列表
     */
    private var currentTab = TranslationFileViewModel.TAB_RECORD

    private val uiHandler = Handler(Looper.getMainLooper())

    /**
     * 播放进度刷新任务
     */
    private val progressRunnable = object : Runnable {
        override fun run() {
            val player = mediaPlayer ?: return
            if (!isPrepared || !player.isPlaying) return
            binding.seekBar.max = player.duration.coerceAtLeast(1)
            if (!binding.seekBar.isPressed) {
                binding.seekBar.progress = player.currentPosition
            }
            binding.tvCurrentTime.text =
                TranslationFileAdapter.formatDuration(player.currentPosition.toLong())
            binding.tvTotalTime.text =
                TranslationFileAdapter.formatDuration(player.duration.toLong())
            uiHandler.postDelayed(this, PROGRESS_REFRESH_INTERVAL)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        FragmentTranslationFileBinding.inflate(inflater, container, false).also {
            binding = it
            return it.root
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[TranslationFileViewModel::class.java]
        initUI()
        addObserver()
        viewModel.loadFiles(currentTab)
    }

    override fun onPause() {
        super.onPause()
        val player = mediaPlayer ?: return
        if (isPrepared && player.isPlaying) {
            player.pause()
            uiHandler.removeCallbacks(progressRunnable)
            updatePlayerUI()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        releasePlayer()
        uiHandler.removeCallbacksAndMessages(null)
    }

    private fun initUI() {
        binding.viewToolBar.tvTitle.text = getString(R.string.translation_file_manager)
        binding.viewToolBar.btnLeft.setOnClickListener { finish(0) }
        binding.viewToolBar.btnRight.gone()

        binding.tabFileType.addTab(
            binding.tabFileType.newTab()
                .setText(R.string.tab_record_file)
                .setTag(TranslationFileViewModel.TAB_RECORD)
        )
        binding.tabFileType.addTab(
            binding.tabFileType.newTab()
                .setText(R.string.tab_translation_file)
                .setTag(TranslationFileViewModel.TAB_TRANSLATION)
        )
        binding.tabFileType.addOnTabSelectedListener(tabSelectedListener)

        adapter = TranslationFileAdapter()
        adapter.setOnItemClickListener { adapter, _, position ->
            val item = (adapter as TranslationFileAdapter).getItem(position)
                ?: return@setOnItemClickListener
            clickItem(item)
        }
        adapter.setOnItemLongClickListener { adapter, _, position ->
            val item = (adapter as TranslationFileAdapter).getItem(position)
                ?: return@setOnItemLongClickListener false
            showDeleteFileDialog(item)
            true
        }
        binding.rvTranslationFile.layoutManager = LinearLayoutManager(requireContext())
        binding.rvTranslationFile.adapter = adapter

        binding.btnPlayPause.setOnClickListener { togglePlay() }
        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                binding.tvCurrentTime.text =
                    TranslationFileAdapter.formatDuration(progress.toLong())
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                seekTo(seekBar?.progress ?: 0)
            }
        })
        updatePlayerUI()
    }

    private fun addObserver() {
        viewModel.fileListMLD.observe(viewLifecycleOwner) { files ->
            adapter.setNewData(files)
            if (files.isNullOrEmpty()) {
                binding.rvTranslationFile.gone()
                binding.tvEmpty.show()
            } else {
                binding.rvTranslationFile.show()
                binding.tvEmpty.gone()
            }
        }
    }

    /**
     * 长按文件：确认后删除
     */
    private fun showDeleteFileDialog(item: TranslationFileItem) {
        TipsDialog.Builder()
            .content(getString(R.string.delete_file_tips))
            .cancelBtn(listener = { dialog, _ ->
                dialog.dismiss()
            })
            .confirmBtn(color = R.color.red_F12C2C, listener = { dialog, _ ->
                dialog.dismiss()
                deleteFile(item)
            })
            .apply {
                contentStyle?.color = R.color.text_color
            }
            .build()
            .show(childFragmentManager, "Delete_File_Tips_Dialog")
    }

    private fun deleteFile(item: TranslationFileItem) {
        if (currentItem?.filePath == item.filePath) {
            stopPlayback()
        }
        val result = FileUtil.deleteFile(item.file)
        JL_Log.d(TAG, "deleteFile", "file : ${item.fileName}, result : $result")
        if (!result) {
            showTips(getString(R.string.op_failed))
        }
        //删除后刷新当前Tab的文件列表
        viewModel.loadFiles(currentTab)
    }

    /**
     * 点击列表项：同一个文件播放/暂停，其他文件切歌播放
     */
    private fun clickItem(item: TranslationFileItem) {
        if (item.filePath == currentItem?.filePath) {
            togglePlay()
        } else {
            playFile(item)
        }
    }

    private fun togglePlay() {
        val item = currentItem ?: return
        val player = mediaPlayer
        if (player == null || !isPrepared) {
            playFile(item)
            return
        }
        if (player.isPlaying) {
            player.pause()
            uiHandler.removeCallbacks(progressRunnable)
        } else {
            player.start()
            uiHandler.removeCallbacks(progressRunnable)
            uiHandler.post(progressRunnable)
        }
        updatePlayerUI()
    }

    private fun playFile(item: TranslationFileItem) {
        releasePlayer()
        currentItem = item
        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setDataSource(item.filePath)
            player.setOnPreparedListener { mp ->
                if (mediaPlayer !== mp) return@setOnPreparedListener
                isPrepared = true
                mp.start()
                updatePlayerUI()
                uiHandler.removeCallbacks(progressRunnable)
                uiHandler.post(progressRunnable)
            }
            player.setOnCompletionListener { mp ->
                if (mediaPlayer !== mp) return@setOnCompletionListener
                uiHandler.removeCallbacks(progressRunnable)
                mp.seekTo(0)
                updatePlayerUI()
            }
            player.setOnErrorListener { _, what, extra ->
                JL_Log.w(
                    TAG, "playFile",
                    "Play failed. file : ${item.fileName}, what : $what, extra : $extra"
                )
                showTips(getString(R.string.play_audio_failed))
                releasePlayer()
                currentItem = null
                updatePlayerUI()
                true
            }
            player.prepareAsync()
            updatePlayerUI()
        } catch (e: IOException) {
            JL_Log.w(TAG, "playFile", "Failed to play. file : ${item.fileName}, error : $e")
            showTips(getString(R.string.play_audio_failed))
            releasePlayer()
            currentItem = null
            updatePlayerUI()
        }
    }

    private fun seekTo(progress: Int) {
        val player = mediaPlayer ?: return
        if (!isPrepared) return
        player.seekTo(progress)
        binding.tvCurrentTime.text =
            TranslationFileAdapter.formatDuration(progress.toLong())
    }

    /**
     * 刷新底部播放器
     */
    private fun updatePlayerUI() {
        if (!isFragmentValid) return
        val item = currentItem
        val player = mediaPlayer
        val isPlaying = player != null && isPrepared && player.isPlaying
        val duration = if (player != null && isPrepared) {
            player.duration.toLong()
        } else {
            item?.durationMs ?: 0L
        }
        val position = if (player != null && isPrepared) {
            player.currentPosition.toLong()
        } else {
            0L
        }
        binding.tvPlayerName.text = item?.fileName ?: getString(R.string.no_selected_audio)
        binding.btnPlayPause.isEnabled = item != null
        binding.btnPlayPause.alpha = if (item != null) 1f else 0.4f
        binding.btnPlayPause.setImageResource(
            if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        binding.tvCurrentTime.text = TranslationFileAdapter.formatDuration(position)
        binding.tvTotalTime.text = TranslationFileAdapter.formatDuration(duration)
        binding.seekBar.isEnabled = item != null
        binding.seekBar.max = duration.coerceAtLeast(1L).toInt()
        if (!binding.seekBar.isPressed) {
            binding.seekBar.progress = position.toInt()
        }
        adapter.setPlayingState(item?.filePath, isPlaying)
    }

    private fun releasePlayer() {
        uiHandler.removeCallbacks(progressRunnable)
        mediaPlayer?.let { player ->
            try {
                player.stop()
            } catch (ignore: IllegalStateException) {
            }
            player.release()
        }
        mediaPlayer = null
        isPrepared = false
    }

    /**
     * 停止播放并清空选中状态
     */
    private fun stopPlayback() {
        releasePlayer()
        currentItem = null
        if (::adapter.isInitialized) {
            adapter.setPlayingState(null, false)
        }
        updatePlayerUI()
    }

    /**
     * 文件类型切换
     */
    private val tabSelectedListener = object : TabLayout.OnTabSelectedListener {
        override fun onTabSelected(tab: TabLayout.Tab) {
            currentTab = tab.tag as? Int ?: TranslationFileViewModel.TAB_RECORD
            stopPlayback()
            viewModel.loadFiles(currentTab)
        }

        override fun onTabUnselected(tab: TabLayout.Tab) {
        }

        override fun onTabReselected(tab: TabLayout.Tab) {
        }
    }
}
