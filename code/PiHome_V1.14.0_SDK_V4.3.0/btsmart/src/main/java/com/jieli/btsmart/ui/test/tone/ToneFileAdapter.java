package com.jieli.btsmart.ui.test.tone;

import androidx.annotation.NonNull;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.viewholder.BaseViewHolder;
import com.jieli.btsmart.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 提示音文件适配器
 * @since 2024/1/25
 */
public class ToneFileAdapter extends BaseQuickAdapter<ToneFile, BaseViewHolder> {

    public ToneFileAdapter() {
        super(R.layout.item_tone);
        addChildClickViewIds(R.id.iv_state);
    }

    @Override
    protected void convert(@NonNull BaseViewHolder viewHolder, ToneFile toneFile) {
        if (null == toneFile) return;
        viewHolder.setText(R.id.tv_seq, toneFile.getSeq() + "");
        viewHolder.setText(R.id.tv_name, toneFile.getName());
        viewHolder.setText(R.id.tv_nickname, String.format(Locale.ENGLISH, "%s: %s",
                getContext().getString(R.string.nickname), toneFile.getNickname()));
        if (null != toneFile.getFile()) {
            viewHolder.setImageResource(R.id.iv_state, R.drawable.ic_check_purple);
            viewHolder.setText(R.id.tv_file_path, String.format(Locale.ENGLISH, "%s: %s",
                    getContext().getString(R.string.file_path), toneFile.getFile().getPath()));
        } else {
            viewHolder.setImageResource(R.id.iv_state, R.drawable.ic_fm_collect_freq_added);
        }
    }

    public List<ToneFile> getSelectedToneList() {
        List<ToneFile> list = new ArrayList<>();
        for (ToneFile tone : getData()) {
            if (tone.getFile() != null) {
                list.add(tone);
            }
        }
        return list;
    }
}
