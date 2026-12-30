package com.jieli.btsmart.data.model.chargingcase;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.charging_case.ChargingCaseInfo;
import com.jieli.jl_http.bean.response.charging_case.ResourceMessage;

import java.util.ArrayList;
import java.util.List;

/**
 * ResourceInfoList
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/3/27
 * note: 资源信息列表
 */
public class ResourceInfoList {

    /**
     * 用户ID
     */
    private final int vid;
    /**
     * 产品ID
     */
    private final int pid;
    /**
     * 资源类型
     */
    @ChargingCaseInfo.ResourceType
    private final int resType;
    /**
     * 资源信息列表
     */
    private final List<ResourceMessage> resources = new ArrayList<>();
    /**
     * 是否加载完毕
     */
    private boolean isLoadFinish;

    public ResourceInfoList(int vid, int pid, int resType) {
        this.vid = vid;
        this.pid = pid;
        this.resType = resType;
    }

    public int getVid() {
        return vid;
    }

    public int getPid() {
        return pid;
    }

    public int getResType() {
        return resType;
    }

    @NonNull
    public List<ResourceMessage> getResources() {
        return resources;
    }

    public boolean isLoadFinish() {
        return isLoadFinish;
    }

    public ResourceInfoList setLoadFinish(boolean loadFinish) {
        isLoadFinish = loadFinish;
        return this;
    }

    public int getResourceSize() {
        return resources.size();
    }

    public void addResourceMessage(ResourceMessage msg) {
        if (null == msg) return;
        if (!resources.contains(msg)) {
            resources.add(msg);
        }
    }

    public void addResourceMsgList(List<ResourceMessage> list) {
        if (null == list || list.isEmpty()) return;
        for (ResourceMessage msg : list) {
            addResourceMessage(msg);
        }
    }

    @Override
    public String toString() {
        return "ResourceInfoList{" +
                "vid=" + vid +
                ", pid=" + pid +
                ", resType=" + resType +
                ", isLoadFinish=" + isLoadFinish +
                ",\nresources=" + resources +
                '}';
    }
}
