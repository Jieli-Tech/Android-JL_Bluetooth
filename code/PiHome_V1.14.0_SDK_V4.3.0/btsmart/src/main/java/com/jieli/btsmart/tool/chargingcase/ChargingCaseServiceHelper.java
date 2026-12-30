package com.jieli.btsmart.tool.chargingcase;

import androidx.core.util.Consumer;

import com.jieli.bluetooth.bean.charging_case.ChargingCaseInfo;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.utils.CommonUtil;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.data.model.basic.OpResult;
import com.jieli.btsmart.data.model.chargingcase.ResourceInfoList;
import com.jieli.jl_http.JL_HttpClient;
import com.jieli.jl_http.bean.param.charging_case.QueryResourcesParam;
import com.jieli.jl_http.bean.response.charging_case.ProductInfo;
import com.jieli.jl_http.bean.response.charging_case.ResourceMessage;
import com.jieli.jl_http.bean.response.charging_case.ResourceMsgList;
import com.jieli.jl_http.interfaces.IActionListener;
import com.jieli.jl_http.util.Constant;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ChargingCaseServiceHelper
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/3/26
 * note: 彩屏仓服务器辅助类
 */
public class ChargingCaseServiceHelper {

    private static final String TAG = "ChargingCaseServiceHelper";

    /**
     * 查询彩屏仓产品信息
     */
    public static final int OP_QUERY_PRODUCT_INFO = 0xA100;
    /**
     * 查询彩屏仓资源信息列表
     */
    public static final int OP_QUERY_RESOURCE_LIST = 0xA101;
    /**
     * 查询彩屏仓资源信息
     */
    public static final int OP_QUERY_RESOURCE = 0xA102;

    private static volatile ChargingCaseServiceHelper instance;

    /**
     * 客户ID
     */
    private int vid;
    /**
     * 产品ID
     */
    private int pid;
    /**
     * 产品信息
     */
    private ProductInfo productInfo;
    /**
     * 资源信息集合
     */
    private final Map<Integer, ResourceInfoList> resourceMap = new HashMap<>();


    private ChargingCaseServiceHelper() {

    }

    public static ChargingCaseServiceHelper getInstance() {
        if (null == instance) {
            synchronized (ChargingCaseServiceHelper.class) {
                if (null == instance) {
                    instance = new ChargingCaseServiceHelper();
                }
            }
        }
        return instance;
    }

    public boolean isResourceLoadFinish(@ChargingCaseInfo.ResourceType int resType, int size) {
        if (size <= 0) return false;
        ResourceInfoList cacheList = resourceMap.get(resType);
        if (null == cacheList || !cacheList.isLoadFinish()) return false;
        return cacheList.getResourceSize() == size;
    }

    public int getVid() {
        return vid;
    }

    public int getPid() {
        return pid;
    }

    public ProductInfo getProductInfo() {
        return productInfo;
    }

    public void queryProductInfo(int vid, int pid, Consumer<OpResult<ProductInfo>> callback) {
        final int op = OP_QUERY_PRODUCT_INFO;
        if (ChargingCaseServiceHelper.this.vid == vid && ChargingCaseServiceHelper.this.pid == pid
                && null != productInfo) { //有缓存信息
            callbackSuccess("queryProductInfo", callback, op, productInfo);
            return;
        }
        JL_HttpClient.getInstance().queryChargingCaseProductInfo(vid, pid, new IActionListener<ProductInfo>() {
            @Override
            public void onSuccess(ProductInfo response) {
                ChargingCaseServiceHelper.this.vid = vid;
                ChargingCaseServiceHelper.this.pid = pid;
                productInfo = response;
                resourceMap.clear();
                callbackSuccess("queryProductInfo", callback, op, response);
            }

            @Override
            public void onError(int code, String message) {
                callbackError("queryProductInfo", callback, op, code, message);
            }
        });
    }

    public void queryResourceList(@ChargingCaseInfo.ResourceType int resType, int offset, int size,
                                  List<String> fileType, Consumer<OpResult<ResourceInfoList>> callback) {
        final int op = OP_QUERY_RESOURCE_LIST;
        if (size <= 0) {
            callbackError("queryResourceList", callback, op, ErrorCode.SUB_ERR_PARAMETER, "Size must be greater than 0.");
            return;
        }
        //查询缓存信息
        ResourceInfoList result = readCacheResource(resType, offset, size);
        if (null != result) {
            callbackSuccess("queryResourceList", callback, op, result);
            return;
        }
        int page = (offset / size) + 1;
        //final int leftSize = offset % size; //如果offset不是size的整数倍，会有问题，需要调用者保证
        QueryResourcesParam param = QueryResourcesParam.buildQueryParam(page, size, getResourceType(resType), fileType);
        JL_Log.d(TAG, "queryResourceList", "param : " + param);
        JL_HttpClient.getInstance().queryChargingCaseResourceList(param, new IActionListener<ResourceMsgList>() {
            @Override
            public void onSuccess(ResourceMsgList response) {
                ResourceInfoList cache = resourceMap.get(resType);
                if (null == cache) {
                    cache = new ResourceInfoList(vid, pid, resType);
                    resourceMap.put(resType, cache);
                }
                cache.addResourceMsgList(response.getResourceList());
                boolean isLoadFinish = cache.getResourceSize() >= response.getTotal();
                cache.setLoadFinish(isLoadFinish);
                //构建回复结果
                ResourceInfoList result = new ResourceInfoList(vid, pid, resType);
                result.addResourceMsgList(response.getResourceList());
                result.setLoadFinish(response.getCurrent() >= response.getPages());
                callbackSuccess("queryResourceList", callback, op, result);
            }

            @Override
            public void onError(int code, String message) {
                callbackError("queryResourceList", callback, op, code, message);
            }
        });
    }

    public void queryResourceByUuid(String uuid, Consumer<OpResult<ResourceMessage>> callback) {
        final int op = OP_QUERY_RESOURCE;
        JL_HttpClient.getInstance().queryChargingCaseResourceByUuid(uuid, new IActionListener<ResourceMessage>() {
            @Override
            public void onSuccess(ResourceMessage response) {
                callbackSuccess("queryResourceByUuid", callback, op, response);
            }

            @Override
            public void onError(int code, String message) {
                callbackError("queryResourceByUuid", callback, op, code, message);
            }
        });
    }

    private String getResourceType(@ChargingCaseInfo.ResourceType int type) {
        switch (type) {
            case ChargingCaseInfo.TYPE_SCREEN_SAVER:
                return Constant.RES_TYPE_SCREEN_SAVER;
            case ChargingCaseInfo.TYPE_BOOT_ANIM:
                return Constant.RES_TYPE_BOOT_ANIMATION;
            case ChargingCaseInfo.TYPE_WALLPAPER:
                return Constant.RES_TYPE_WALLPAPER;
            default:
                return null;
        }
    }

    private ResourceInfoList readCacheResource(@ChargingCaseInfo.ResourceType int resType, int offset, int size) {
        ResourceInfoList cacheList = resourceMap.get(resType);
        if (null == cacheList) return null;
        int len = offset + size;
        int cacheSize = cacheList.getResourceSize();
        if (len > cacheSize && !cacheList.isLoadFinish()) { //缓存不足
            return null;
        }
        List<ResourceMessage> cache = cacheList.getResources();
        List<ResourceMessage> result = (len <= cacheSize) ? cache.subList(offset, len) : cache;
        ResourceInfoList resultList = new ResourceInfoList(vid, pid, resType);
        resultList.addResourceMsgList(result);
        resultList.setLoadFinish(result.size() == cacheSize);
        return resultList;
    }

    private <T> void callbackSuccess(String method, Consumer<OpResult<T>> callback, int op, T result) {
        JL_Log.d(TAG, "callbackSuccess", CommonUtil.formatString("(%s) | op : %s ---> %s",
                method, CommonUtil.formatInt(op), result));
        if (null == callback) return;
        callback.accept(new OpResult<T>(op)
                .setCode(ErrorCode.ERR_NONE)
                .setData(result));
    }

    private <T> void callbackError(String method, Consumer<OpResult<T>> callback, int op, int code, String message) {
        JL_Log.e(TAG, "callbackError", CommonUtil.formatString("(%s) | op : %s ---> code : %s, %s",
                method, CommonUtil.formatInt(op), CommonUtil.formatInt(code), message));
        if (null == callback) return;
        callback.accept(new OpResult<T>(op)
                .setCode(code)
                .setMessage(message));
    }

}
