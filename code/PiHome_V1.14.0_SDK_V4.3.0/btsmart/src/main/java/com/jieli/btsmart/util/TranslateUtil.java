package com.jieli.btsmart.util;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telephony.TelephonyManager;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.bean.translation.TranslationMode;
import com.jieli.bluetooth.utils.CommonUtil;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * TranslateUtil
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 翻译功能工具类
 * @since 2025/8/5
 */
public class TranslateUtil {
    public static final SimpleDateFormat SIMPLE_DATE_FORMAT = new SimpleDateFormat("yyyyMMddHHmmss", Locale.ENGLISH);
    public static final SimpleDateFormat RECORD_DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH);
    public static final SimpleDateFormat YEAR_DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH);
    public static final SimpleDateFormat MONTH_DATE_FORMAT = new SimpleDateFormat("yyyy-MM", Locale.ENGLISH);

    public static final String PCM_SUFFIX = ".pcm";
    public static final String WAV_SUFFIX = ".wav";
    public static final String OPUS_SUFFIX = ".opus";
    public static final String JLA_SUFFIX = ".jla";

    public static long currentTime() {
        return Calendar.getInstance().getTimeInMillis();
    }

    public static String formatTime(long time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        return SIMPLE_DATE_FORMAT.format(calendar.getTime());
    }

    public static String formatSessionTime(long time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        return RECORD_DATE_FORMAT.format(calendar.getTime());
    }

    public static String getDateString() {
        return SIMPLE_DATE_FORMAT.format(Calendar.getInstance().getTime());
    }

    /**
     * 格式化设备地址作为文件/目录名
     * <p>
     * Android MediaPlayer 无法播放路径中带 ':' 的音频文件, 因此把 MAC 地址
     * (如 E4:82:58:FA:1C:98) 的分隔符去掉后再拼路径。
     * </p>
     *
     * @param address String 设备地址
     * @return String 可安全用于文件路径的地址
     */
    public static String formatDeviceAddress(String address) {
        if (TextUtils.isEmpty(address)) return "";
        //与 TtsTask.getMac()/TranslationImpl 保持一致: E4:82:58:FA:1C:98 -> E4_82_58_FA_1C_98
        return address.replace(":", "_");
    }

    /**
     * 去掉音频路径中的 ':' 分隔符
     * <p>
     * Android MediaPlayer 无法播放路径中带 ':' 的音频文件, 旧版本用 MAC 地址
     * (E4:82:58:FA:1C:98) 做目录名会触发播放失败。
     * </p>
     *
     * @param path String 音频路径
     * @return String 去掉 ':' 后的路径
     */
    public static String normalizeAudioPath(String path) {
        if (TextUtils.isEmpty(path)) return path;
        //旧路径: .../translation/E4:82:58:FA:1C:98/xxx.wav
        //新路径: .../translation/E4_82_58_FA_1C_98/xxx.wav
        return path.replace(":", "_");
    }

    public static String formatYearDateString(long time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        return YEAR_DATE_FORMAT.format(calendar.getTime());
    }

    public static String formatMonthDateString(@NonNull Date date) {
        return MONTH_DATE_FORMAT.format(date);
    }

    public static boolean isSameDay(Date date1, Date date2) {
        if (null == date1 || null == date2) return false;
        Calendar calendar1 = Calendar.getInstance();
        calendar1.setTime(date1);
        Calendar calendar2 = Calendar.getInstance();
        calendar2.setTime(date2);
        return calendar1.get(Calendar.YEAR) == calendar2.get(Calendar.YEAR) &&
                calendar1.get(Calendar.MONTH) == calendar2.get(Calendar.MONTH) &&
                calendar1.get(Calendar.DAY_OF_MONTH) == calendar2.get(Calendar.DAY_OF_MONTH);
    }

    public static boolean isSameMonth(Date date1, Date date2) {
        if (null == date1 || null == date2) return false;
        Calendar calendar1 = Calendar.getInstance();
        calendar1.setTime(date1);
        Calendar calendar2 = Calendar.getInstance();
        calendar2.setTime(date2);
        return calendar1.get(Calendar.YEAR) == calendar2.get(Calendar.YEAR) &&
                calendar1.get(Calendar.MONTH) == calendar2.get(Calendar.MONTH);
    }

    public static long getDayStartTime(@NonNull Date date) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        return calendar.getTimeInMillis();
    }

    public static long getDayEndTime(@NonNull Date date) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        calendar.set(Calendar.HOUR_OF_DAY, 23);
        calendar.set(Calendar.MINUTE, 59);
        calendar.set(Calendar.SECOND, 59);
        return calendar.getTimeInMillis();
    }

    public static String formatDuration(int duration) {
        int hour = duration / 3600;
        int min = duration / 60 % 60;
        int sec = duration % 60;
        return CommonUtil.formatString("%02d:%02d:%02d", hour, min, sec);
    }

    public static String formatDurationToHm(int duration) {
        int min = duration / 60 % 60;
        int sec = duration % 60;
        return CommonUtil.formatString("%02d:%02d", min, sec);
    }

    /**
     * 获取映射后的模式
     *
     * @param mode TranslationMode 翻译模式信息
     * @return int 映射后的模式
     */
    public static int getTranslationMode(TranslationMode mode) {
        if (null == mode) return -1;
        return mode.getMode() == TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO ?
                TranslationMode.MODE_CALL_TRANSLATION : mode.getMode();
    }

    /**
     * 判断手机是否处于电话状态
     *
     * @param context Context 上下文
     * @return boolean 结果
     */
    public static boolean isPhoneInCall(@NonNull Context context) {
        return getPhoneCallState(context) == TelephonyManager.CALL_STATE_OFFHOOK;
    }

    /**
     * 判断手机是否处于通话活跃状态（来电响铃或通话中）
     * <p>
     * 与 {@link #isPhoneInCall(Context)} 的区别：来电响铃也算活跃。
     * 设备在来电响铃的瞬间就会上报通话状态，此时 TelephonyManager 还是 CALL_STATE_RINGING，
     * 翻译被来电打断的判定若只认 OFFHOOK 会漏掉这次上报。
     * </p>
     *
     * @param context Context 上下文
     * @return boolean 结果
     */
    public static boolean isPhoneCallActive(@NonNull Context context) {
        final int callState = getPhoneCallState(context);
        return callState == TelephonyManager.CALL_STATE_RINGING
                || callState == TelephonyManager.CALL_STATE_OFFHOOK;
    }

    /**
     * 获取手机通话状态
     * <p>
     * 无权限或电话服务不可用时按空闲处理，避免误判打断翻译。
     * </p>
     *
     * @param context Context 上下文
     * @return int TelephonyManager 定义的通话状态
     */
    private static int getPhoneCallState(@NonNull Context context) {
        TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm == null) return TelephonyManager.CALL_STATE_IDLE;
        // 检查权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                // 如果没有权限，无法准确判断通话状态
                // 可以根据应用逻辑决定返回值，这里返回空闲作为安全选择
                return TelephonyManager.CALL_STATE_IDLE;
            }
        }
        //多卡场景下 getCallState() 只返回默认卡的状态, 非默认卡来电依赖设备侧上报
        return tm.getCallState();
    }
}
