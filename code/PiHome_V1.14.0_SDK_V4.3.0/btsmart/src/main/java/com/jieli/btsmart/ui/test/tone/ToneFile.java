package com.jieli.btsmart.ui.test.tone;

import java.io.File;

/**
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 提示音文件
 * @since 2024/1/25
 */
public class ToneFile {
    /**
     * 序号
     */
    private final int seq;
    /**
     * 文件名
     */
    private final String name;
    /**
     * 昵称
     */
    private final String nickname;
    /**
     * PCM文件路径
     */
    private File file;
    /**
     * WTS文件路径
     */
    private File wtsFile;

    public ToneFile(int seq, String name, String nickname) {
        this.seq = seq;
        this.name = name;
        this.nickname = nickname;
    }

    public int getSeq() {
        return seq;
    }

    public String getName() {
        return name;
    }

    public String getNickname() {
        return nickname;
    }

    public File getFile() {
        return file;
    }

    public void setFile(File file) {
        this.file = file;
    }

    public File getWtsFile() {
        return wtsFile;
    }

    public void setWtsFile(File wtsFile) {
        this.wtsFile = wtsFile;
    }

    @Override
    public String toString() {
        return "ToneFile{" +
                "seq=" + seq +
                ", name='" + name + '\'' +
                ", nickname='" + nickname + '\'' +
                ", file=" + file +
                ", wtsFile=" + wtsFile +
                '}';
    }
}
