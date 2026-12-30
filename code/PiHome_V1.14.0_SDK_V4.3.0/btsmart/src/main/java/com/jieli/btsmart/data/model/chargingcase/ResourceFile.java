package com.jieli.btsmart.data.model.chargingcase;

import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.charging_case.ChargingCaseInfo;
import com.jieli.bluetooth.bean.settings.v0.ResourceInfo;
import com.jieli.btsmart.util.ChargingBinUtil;
import com.jieli.jl_http.bean.response.charging_case.ResourceMessage;
import com.jieli.jl_http.util.Constant;

import java.io.File;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Objects;

/**
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 资源文件
 * @since 2023/12/7
 */
public class ResourceFile implements Parcelable {

    /**
     * 不存在状态
     */
    public static final int STATE_NOT_EXIST = 0;
    /**
     * 已存在状态
     */
    public static final int STATE_ALREADY_EXIST = 1;
    /**
     * 正在使用状态
     */
    public static final int STATE_USING = 2;


    @IntDef(value = {
            STATE_NOT_EXIST,
            STATE_ALREADY_EXIST,
            STATE_USING,
    })
    @Retention(RetentionPolicy.SOURCE)
    public @interface ResourceState {
    }

    public static String printResourceState(@ResourceState int state) {
        switch (state) {
            case STATE_NOT_EXIST:
                return "STATE_NOT_EXIST(0)";
            case STATE_ALREADY_EXIST:
                return "STATE_ALREADY_EXIST(1)";
            case STATE_USING:
                return "STATE_USING(2)";
            default:
                return "STATE_UNKNOWN(" + state + ")";
        }
    }

    /**
     * 服务器资源信息
     */
    private ResourceMessage serviceFile;
    /**
     * 本地资源类型
     */
    @ChargingCaseInfo.ResourceType
    private int resType;
    /**
     * 本地资源信息
     */
    private File localFile;
    /**
     * 设备存储状态
     */
    @ResourceState
    private int devState = STATE_NOT_EXIST;
    /**
     * 设备资源信息
     */
    private ResourceInfo devFile;

    public ResourceFile() {
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeParcelable(this.serviceFile, flags);
        dest.writeInt(this.resType);
        dest.writeValue(this.localFile);
        dest.writeInt(this.devState);
        dest.writeParcelable(this.devFile, flags);
    }

    protected ResourceFile(Parcel in) {
        this.serviceFile = in.readParcelable(ResourceMessage.class.getClassLoader());
        this.resType = in.readInt();
        this.localFile = (File) in.readValue(File.class.getClassLoader());
        this.devState = in.readInt();
        this.devFile = in.readParcelable(ResourceInfo.class.getClassLoader());
    }

    public static final Creator<ResourceFile> CREATOR = new Creator<ResourceFile>() {
        @Override
        public ResourceFile createFromParcel(Parcel source) {
            return new ResourceFile(source);
        }

        @Override
        public ResourceFile[] newArray(int size) {
            return new ResourceFile[size];
        }
    };

    public ResourceMessage getServiceFile() {
        return serviceFile;
    }

    public ResourceFile setServiceFile(ResourceMessage serviceFile) {
        this.serviceFile = serviceFile;
        return this;
    }

    public int getResType() {
        return resType;
    }

    public File getLocalFile() {
        return localFile;
    }

    public ResourceFile setLocalFile(@ChargingCaseInfo.ResourceType int resType, File localFile) {
        this.resType = resType;
        this.localFile = localFile;
        return this;
    }

    @ResourceState
    public int getDevState() {
        return devState;
    }

    public ResourceFile setDevState(@ResourceState int devState) {
        this.devState = devState;
        return this;
    }

    public ResourceInfo getDevFile() {
        return devFile;
    }

    public ResourceFile setDevFile(ResourceInfo devFile) {
        this.devFile = devFile;
        return this;
    }

    public int getId() {
        if (null != serviceFile) {
            return serviceFile.getId().hashCode();
        }
        if (null != localFile) {
            return localFile.hashCode();
        }
        return -1;
    }

    @ChargingCaseInfo.ResourceType
    public int getType() {
        if (null != serviceFile) {
            switch (serviceFile.getType()) {
                case Constant.RES_TYPE_SCREEN_SAVER:
                    return ChargingCaseInfo.TYPE_SCREEN_SAVER;
                case Constant.RES_TYPE_BOOT_ANIMATION:
                    return ChargingCaseInfo.TYPE_BOOT_ANIM;
                case Constant.RES_TYPE_WALLPAPER:
                    return ChargingCaseInfo.TYPE_WALLPAPER;
            }
        }
        return resType;
    }

    @NonNull
    public String getName() {
        if (null != serviceFile) {
            String fileName = serviceFile.getName();
            if (!fileName.contains(".")) {
                fileName = fileName + "." + ChargingBinUtil.getFileSuffix(serviceFile.getUrl());
            }
            return fileName;
        }
        if (null != localFile) {
            return localFile.getName();
        }
        return "";
    }

    @NonNull
    public String getPath() {
        if (null != serviceFile) {
            return serviceFile.getUrl();
        }
        if (null != localFile) {
            return localFile.getPath();
        }
        return "";
    }

    public String getLockFilePath() {
        if (null != serviceFile) {
            return serviceFile.getLockUrl();
        }
        return "";
    }

    public String getFileName() {
        return ChargingBinUtil.getFileNameByPath(getName(), true);
    }

    public boolean isGif() {
        return ChargingBinUtil.isGif(getPath());
    }

    /**
     * 是否设备正在使用的资源
     *
     * @return 结果
     */
    public boolean isDeviceUsing() {
        return devState == STATE_USING;
    }

    public boolean isCustomResource() {
        return getType() == ChargingCaseInfo.TYPE_SCREEN_SAVER && (getName().toUpperCase().startsWith(ResourceInfo.CUSTOM_SCREEN_NAME)
                || getName().equalsIgnoreCase(ResourceInfo.CUSTOM_SCREEN_NAME))
                || getType() == ChargingCaseInfo.TYPE_WALLPAPER && (getName().toLowerCase().startsWith(ResourceInfo.CUSTOM_WALLPAPER_NAME)
                || getName().equalsIgnoreCase(ResourceInfo.CUSTOM_WALLPAPER_NAME));
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        ResourceFile that = (ResourceFile) o;
        return Objects.equals(serviceFile, that.serviceFile) && Objects.equals(localFile, that.localFile);
    }

    @Override
    public int hashCode() {
        return Objects.hash(serviceFile, localFile);
    }

    @Override
    public String toString() {
        return "ResourceFile{" +
                "serviceFile=" + serviceFile +
                ",\nresType=" + ChargingCaseInfo.printResourceType(getType()) +
                ", localFile=" + (null == localFile ? "" : localFile.getPath()) +
                ",\ndevState=" + printResourceState(devState) +
                ", devFile=" + devFile +
                '}';
    }
}
