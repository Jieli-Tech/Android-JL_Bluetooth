package com.jieli.btsmart.ui.device;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.jieli.bluetooth.bean.BleScanMessage;
import com.jieli.bluetooth.bean.base.BaseError;
import com.jieli.bluetooth.bean.base.CommandBase;
import com.jieli.bluetooth.bean.command.tws.NotifyAdvInfoCmd;
import com.jieli.bluetooth.bean.command.tws.RequestAdvOpCmd;
import com.jieli.bluetooth.bean.device.DevBroadcastMsg;
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice;
import com.jieli.bluetooth.bean.parameter.NotifyAdvInfoParam;
import com.jieli.bluetooth.bean.parameter.RequestAdvOpParam;
import com.jieli.bluetooth.bean.response.ADVInfoResponse;
import com.jieli.bluetooth.constant.BluetoothConstant;
import com.jieli.bluetooth.constant.Command;
import com.jieli.bluetooth.constant.Constants;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.constant.StateCode;
import com.jieli.bluetooth.impl.rcsp.RCSPController;
import com.jieli.bluetooth.interfaces.IActionCallback;
import com.jieli.bluetooth.interfaces.OnReconnectHistoryRecordListener;
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback;
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback;
import com.jieli.bluetooth.utils.BluetoothUtil;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.btsmart.R;
import com.jieli.btsmart.constant.SConstant;
import com.jieli.btsmart.data.adapter.DeviceListAdapterModify;
import com.jieli.btsmart.data.model.device.HistoryDevice;
import com.jieli.btsmart.ui.CommonActivity;
import com.jieli.btsmart.ui.base.BaseFragment;
import com.jieli.btsmart.ui.search.SearchDeviceFragment;
import com.jieli.btsmart.ui.settings.device.DeviceSettingsFragment;
import com.jieli.btsmart.ui.widget.LoadingDialog;
import com.jieli.btsmart.ui.widget.connect.ScanDeviceDialogModify;
import com.jieli.btsmart.util.NetworkStateHelper;
import com.jieli.btsmart.util.PermissionUtil;
import com.jieli.btsmart.util.UIHelper;
import com.jieli.jl_dialog.Jl_Dialog;

import permissions.dispatcher.NeedsPermission;
import permissions.dispatcher.OnPermissionDenied;
import permissions.dispatcher.OnShowRationale;
import permissions.dispatcher.PermissionRequest;
import permissions.dispatcher.RuntimePermissions;

import static android.content.Context.VIBRATOR_SERVICE;

/**
 * @author : chensenhua
 * @e-mail : chensenhua@zh-jieli.com
 * @date : 2020/11/6 3:09 PM
 * @desc :
 */
@RuntimePermissions
public class DeviceListFragmentModify extends BaseFragment implements NetworkStateHelper.Listener {

    private DeviceListAdapterModify mAdapter;
    private ScanDeviceDialogModify scanDeviceDialog;
    private final RCSPController mRCSPController = RCSPController.getInstance();
    private final Handler mUIHandler = new Handler(Looper.getMainLooper());
    private LoadingDialog mLoadingDialog;

    private DeviceStateReceiver mReceiver;

    public static DeviceListFragmentModify newInstance() {
        return new DeviceListFragmentModify();
    }

    @SuppressLint({"ClickableViewAccessibility", "MissingPermission"})
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_device_list, container, false);
        RecyclerView recyclerView = view.findViewById(R.id.rl_device_list_container);
        recyclerView.setVisibility(View.VISIBLE);
        mAdapter = new DeviceListAdapterModify(mRCSPController);
        mAdapter.setEmptyView(View.inflate(requireContext(), R.layout.view_unconnected_device_1, null));
        recyclerView.setAdapter(mAdapter);
        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));

        mAdapter.setOnItemClickListener((adapter, view13, position) -> {
            if (mAdapter.isEditMode()) return;
            HistoryDevice historyDevice = mAdapter.getItem(position);
            BluetoothDevice device = BluetoothUtil.getRemoteDevice(historyDevice.getDevice().getAddress());
            if (mAdapter.isUsingDevice(historyDevice)) {
                Bundle bundle = new Bundle();
                bundle.putParcelable(SConstant.KEY_DEVICE, device);
                bundle.putParcelable(SConstant.KEY_ADV_INFO, null);
                CommonActivity.startCommonActivity(DeviceListFragmentModify.this, SConstant.REQUEST_CODE_DEVICE_SETTINGS,
                        DeviceSettingsFragment.class.getCanonicalName(), bundle);
            } else if (mAdapter.isConnectedDevice(historyDevice)) {
                mRCSPController.switchUsingDevice(device);
            } else if (historyDevice.getState() == HistoryDevice.STATE_DISCONNECT) {
                if (!BluetoothUtil.isBluetoothEnable()) {
                    showTips(getString(R.string.bluetooth_not_enable));
                    return;
                }
                historyDevice.setState(HistoryDevice.STATE_RECONNECT);
                mAdapter.notifyItemChanged(mAdapter.getItemPosition(historyDevice));
                mRCSPController.connectHistoryBtDevice(historyDevice.getDevice(), 0, new OnReconnectHistoryRecordListener() {
                    @Override
                    public void onSuccess(HistoryBluetoothDevice history) {

                    }

                    @Override
                    public void onFailed(HistoryBluetoothDevice history, BaseError error) {
                        if (null == history) return;
                        //用户主动停止回连时，stopReconnect 以 ERR_NONE 回调失败，此时不需要重试连接 或者 返回设备正在连接，也不需要处理
                        if (null != error && (error.getSubCode() == ErrorCode.ERR_NONE ||
                                error.getSubCode() == ErrorCode.SUB_ERR_DEVICE_CONNECTING)) {
                            if (mAdapter != null) {
                                mAdapter.syncHistoryDevice();
                            }
                            return;
                        }
                        final BluetoothDevice device1 = BluetoothUtil.getRemoteDevice(history.getAddress());
                        if (null != device1 && UIHelper.isHeadsetType(history.getChipType())) { //TWS耳机类型增加重试连接
                            if (history.getType() == BluetoothConstant.PROTOCOL_TYPE_SPP) {
                                mRCSPController.getBtOperation().connectSPPDevice(device1);
                            } else {
                                mRCSPController.getBtOperation().connectBLEDevice(device1);
                            }
                        }
                        if (mAdapter != null) {
                            mAdapter.syncHistoryDevice();
                        }
                    }
                });
            }
        });

        mAdapter.setOnItemLongClickListener((adapter, view12, position) -> {
            mAdapter.setEditMode(!mAdapter.isEditMode());
            Vibrator vibrator = (Vibrator) requireActivity().getSystemService(VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {// 判断手机硬件是否有振动器
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    AudioAttributes audioAttributes = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .build();
                    vibrator.vibrate(10, audioAttributes);
                } else {
                    vibrator.vibrate(10);
                }
            }
            return true;
        });

        mAdapter.addChildClickViewIds(R.id.iv_device_list_remove_history, R.id.iv_device_list_location);
        mAdapter.setOnItemChildClickListener((adapter, view1, position) -> {
            if (view1.getId() == R.id.iv_device_list_remove_history) {
                showIgnoreDeviceDialog(mAdapter.getItem(position).getDevice());
            } else if (view1.getId() == R.id.iv_device_list_location) {
                Bundle bundle = new Bundle();
                bundle.putString(SConstant.KEY_SEARCH_DEVICE_ADDR, mAdapter.getItem(position).getDevice().getAddress());
                CommonActivity.startCommonActivity(getActivity(), SearchDeviceFragment.class.getCanonicalName(), bundle);
            }
        });


        requireActivity().findViewById(R.id.tv_toolbar_add_device).setOnClickListener(v -> tryToShowScanDeviceDialog());

        //点击其他地方取消编辑模式
        recyclerView.setOnTouchListener((v, event) -> {
            if (v.getId() != 0) {
                if (event.getAction() == MotionEvent.ACTION_DOWN) {
                    mAdapter.setEditMode(false);
                }
            }
            return false;
        });
        view.findViewById(R.id.tv_device_list_no_network).setVisibility(NetworkStateHelper.getInstance().isNetworkIsAvailable() ? View.GONE : View.VISIBLE);
        return view;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        DeviceListFragmentModifyPermissionsDispatcher.onRequestPermissionsResult(this, requestCode, grantResults);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mRCSPController.addBTRcspEventCallback(btEventCallback);
        NetworkStateHelper.getInstance().registerListener(this);
    }

    @Override
    public void onStart() {
        super.onStart();
        addReceiver();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (PermissionUtil.checkHasConnectPermission(requireContext())) {
            mAdapter.syncHistoryDevice();
        }
    }

    @Override
    public void onStop() {
        super.onStop();
        removeReceiver();
    }

    @Override
    public void onDestroyView() {
        mRCSPController.removeBTRcspEventCallback(btEventCallback);
        NetworkStateHelper.getInstance().unregisterListener(this);
        super.onDestroyView();
    }

    @NeedsPermission({Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,})
    public void requestLocationPermissionForScan() {
        disPermissionTipsDialog();
        showScanDeviceDialog();
    }

    @OnShowRationale({
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
    })
    public void showRelationForLocationPermission(PermissionRequest request) {
        disPermissionTipsDialog();
        showLocationPermissionTipsDialog(request);
    }

    @OnPermissionDenied({
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
    })
    public void onLocationDenied() {
        disPermissionTipsDialog();
        UIHelper.showAppSettingDialog(DeviceListFragmentModify.this, getString(R.string.permissions_tips_02) + getString(R.string.permission_location));
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    @NeedsPermission({Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN})
    public void requestBluetoothPermission() {
        disPermissionTipsDialog();
        mAdapter.syncHistoryDevice();
        tryToShowScanDeviceDialog();
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    @OnShowRationale({Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN})
    public void showBluetoothPermissionTips(PermissionRequest request) {
        disPermissionTipsDialog();
        showBluetoothPermissionTipsDialog(request);
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    @OnPermissionDenied({Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN})
    public void bluetoothPermissionDenied() {
        disPermissionTipsDialog();
        UIHelper.showAppSettingDialog(DeviceListFragmentModify.this, getString(R.string.permissions_tips_02) + getString(R.string.permission_bluetooth));
    }

    private void tryToShowScanDeviceDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { //检查蓝牙权限
            if (!PermissionUtil.checkHasScanPermission(requireContext()) || !PermissionUtil.checkHasConnectPermission(requireContext())) {
                showPermissionTipsDialog(getString(R.string.connect_bt_permission));
                DeviceListFragmentModifyPermissionsDispatcher.requestBluetoothPermissionWithPermissionCheck(this);
                return;
            }
        }
        if (!PermissionUtil.isHasLocationPermission(requireContext())) { //检查位置权限
            showPermissionTipsDialog(getString(R.string.scan_bt_location_permission));
            DeviceListFragmentModifyPermissionsDispatcher.requestLocationPermissionForScanWithPermissionCheck(this);
            return;
        }
        showScanDeviceDialog();
    }

    private void showScanDeviceDialog() {
        if (scanDeviceDialog == null) {
            scanDeviceDialog = new ScanDeviceDialogModify();
        }
        if (!scanDeviceDialog.isShow()) {
            scanDeviceDialog.show(getChildFragmentManager(), ScanDeviceDialogModify.class.getCanonicalName());
        }
    }

    private void showLocationPermissionTipsDialog(PermissionRequest request) {
        Jl_Dialog dialog = Jl_Dialog.builder()
                .title(getString(R.string.dialog_tips))
                .content(getString(R.string.scan_bt_location_permission))
                .right(getString(R.string.setting))
                .rightColor(ContextCompat.getColor(requireContext(), R.color.blue_448eff))
                .rightClickListener((v, dialogFragment) -> {
                    dialogFragment.dismiss();
                    if (request != null) {
                        request.proceed();
                    }
                })
                .left(getString(R.string.cancel))
                .leftColor(ContextCompat.getColor(requireContext(), R.color.gray_CECECE))
                .leftClickListener((v, dialogFragment) -> {
                    dialogFragment.dismiss();
                    if (request != null) {
                        request.cancel();
                    }
                })
                .cancel(false)
                .build();
        dialog.show(getChildFragmentManager(), "request_location_permission");
    }

    private void showBluetoothPermissionTipsDialog(PermissionRequest request) {
        Jl_Dialog jl_dialog = Jl_Dialog.builder()
                .title(getString(R.string.dialog_tips))
                .content(getString(R.string.connect_bt_permission))
                .right(getString(R.string.setting))
                .rightColor(ContextCompat.getColor(requireContext(), R.color.blue_448eff))
                .rightClickListener((v, dialogFragment) -> {
                    dialogFragment.dismiss();
                    if (null != request) {
                        request.proceed();
                    }
                })
                .left(getString(R.string.cancel))
                .leftColor(ContextCompat.getColor(requireContext(), R.color.gray_CECECE))
                .leftClickListener((v, dialogFragment) -> dialogFragment.dismiss())
                .cancel(false)
                .build();
        jl_dialog.show(getChildFragmentManager(), "request_bluetooth_permission");
    }

    @Override
    public void onNetworkStateChange(int type, boolean available) {
        requireView().findViewById(R.id.tv_device_list_no_network).setVisibility(available ? View.GONE : View.VISIBLE);
    }

    private final BTRcspEventCallback btEventCallback = new BTRcspEventCallback() {
        @Override
        public void onConnection(BluetoothDevice device, int status) {
            JL_Log.i(TAG, "-onConnection- device : " + device + ", status = " + status);
            if (status == StateCode.CONNECTION_CONNECTING) {
                showConnectingDialog();
            } else {
                dismissConnectingDialog();
                if (status == StateCode.CONNECTION_OK) {
                    getAdvInfo(device);
                }
            }
            if (mAdapter != null && device != null) {
                mUIHandler.postDelayed(() -> mAdapter.updateHistoryDeviceByStatus(device, status), 300);
            }
        }


        @Override
        public void onBondStatus(BluetoothDevice device, int status) {
            JL_Log.d(TAG, "-onBondStatus- status = " + status);
            if (status == BluetoothDevice.BOND_NONE) {
                mUIHandler.postDelayed(() -> mAdapter.syncHistoryDevice(), 300);
            }
        }

        @Override
        public void onDeviceBroadcast(BluetoothDevice device, DevBroadcastMsg broadcast) {
            mAdapter.updateHistoryDeviceByBtDevice(device, UIHelper.convertADVInfoFromDevBroadcastMsg(broadcast));
        }

        @Override
        public void onDeviceCommand(BluetoothDevice device, CommandBase cmd) {
            if (cmd.getId() == Command.CMD_ADV_DEVICE_NOTIFY) {
                NotifyAdvInfoCmd advInfoCmd = (NotifyAdvInfoCmd) cmd;
                NotifyAdvInfoParam param = advInfoCmd.getParam();
                BleScanMessage bleScanMessage = UIHelper.convertBleScanMsgFromNotifyADVInfo(param);
                ADVInfoResponse response = UIHelper.convertADVInfoFromBleScanMessage(bleScanMessage);
                mAdapter.updateHistoryDeviceByBtDevice(device, response);
            } else if (cmd.getId() == Command.CMD_ADV_DEV_REQUEST_OPERATION) {
                RequestAdvOpCmd requestAdvOpCmd = (RequestAdvOpCmd) cmd;
                RequestAdvOpParam param = requestAdvOpCmd.getParam();
                if (param != null) {
                    switch (param.getOp()) {
                        case Constants.ADV_REQUEST_OP_UPDATE_CONFIGURE: {
                            getAdvInfo(device);
                            break;
                        }
                        case Constants.ADV_REQUEST_OP_UPDATE_AFTER_REBOOT: {
//                                mView.devNeedReboot();
                            break;
                        }
                    }
                }
            }
        }

        @Override
        public void onSwitchConnectedDevice(BluetoothDevice device) {
            mAdapter.syncHistoryDevice();
        }
    };

    private boolean isCanUseTws(BluetoothDevice device) {
        return UIHelper.isSupportTws(mRCSPController, device);
    }

    private void getAdvInfo(BluetoothDevice device) {
        if (!isCanUseTws(device)) return;
        mRCSPController.getDeviceSettingsInfo(device, 0xffffffff, new OnRcspActionCallback<ADVInfoResponse>() {
            @Override
            public void onSuccess(BluetoothDevice device, ADVInfoResponse message) {
                mAdapter.updateHistoryDeviceByBtDevice(device, message);
            }

            @Override
            public void onError(BluetoothDevice device, BaseError error) {

            }
        });
    }

    private void showIgnoreDeviceDialog(final HistoryBluetoothDevice historyBluetoothDevice) {
        Jl_Dialog jl_dialog = Jl_Dialog.builder()
                .title(getString(R.string.tips))
                .content(getString(R.string.remove_history_device_tips))
                .cancel(false)
                .left(getString(R.string.cancel))
                .leftColor(getResources().getColor(R.color.gray_9A9A9A))
                .leftClickListener((v, dialogFragment) -> dialogFragment.dismiss())
                .right(getString(R.string.confirm))
                .rightColor(getResources().getColor(R.color.blue_text_color))
                .rightClickListener((v, dialogFragment) -> {
                    dialogFragment.dismiss();
                    mRCSPController.removeHistoryBtDevice(historyBluetoothDevice, new IActionCallback<HistoryBluetoothDevice>() {
                        @Override
                        public void onSuccess(HistoryBluetoothDevice message) {
                            mAdapter.syncHistoryDevice();
                        }

                        @Override
                        public void onError(BaseError error) {
                            //这里也需要同步记录，可能是调用移除配对接口失败的情况
                            mAdapter.syncHistoryDevice();
                        }
                    });
                })
                .build();
        jl_dialog.show(getChildFragmentManager(), jl_dialog.getClass().getCanonicalName());
    }


    private void showConnectingDialog() {
        if (isDetached() || !isAdded()) return;
        if (scanDeviceDialog != null && scanDeviceDialog.isShow()) {
            scanDeviceDialog.dismiss();
            scanDeviceDialog = null;
        }
        if (mLoadingDialog == null) {
            mLoadingDialog = new LoadingDialog();
        }
        if (!mLoadingDialog.isShow()) {
            mLoadingDialog.show(getChildFragmentManager(), mLoadingDialog.getClass().getCanonicalName());
        }
    }

    private void dismissConnectingDialog() {
        if (isDetached() || !isAdded()) return;
        if (mLoadingDialog != null) {
            if (mLoadingDialog.isShow()) {
                mLoadingDialog.dismiss();
            }
            mLoadingDialog = null;
        }
    }

    private void addReceiver() {
        if (mReceiver == null) {
            mReceiver = new DeviceStateReceiver();
            IntentFilter filter = new IntentFilter(SConstant.ACTION_DEVICE_CONNECTION_CHANGE);
            ContextCompat.registerReceiver(requireContext(), mReceiver, filter, ContextCompat.RECEIVER_EXPORTED);
        }
    }

    private void removeReceiver() {
        if (null != mReceiver) {
            requireContext().unregisterReceiver(mReceiver);
            mReceiver = null;
        }
    }

    private final class DeviceStateReceiver extends BroadcastReceiver {

        @Override
        public void onReceive(Context context, Intent intent) {
            if (null == intent) return;
            String action = intent.getAction();
            if (TextUtils.isEmpty(action)) return;
            if (action.equals(SConstant.ACTION_DEVICE_CONNECTION_CHANGE)) {
                int state = intent.getIntExtra(SConstant.KEY_CONNECTION, StateCode.CONNECTION_DISCONNECT);
                JL_Log.d(TAG, "DeviceStateReceiver", "ACTION_DEVICE_CONNECTION_CHANGE ---> state = " + state);
                if (state == StateCode.CONNECTION_CONNECTING) {
                    showConnectingDialog();
                } else {
                    dismissConnectingDialog();
                }
            }
        }
    }
}
