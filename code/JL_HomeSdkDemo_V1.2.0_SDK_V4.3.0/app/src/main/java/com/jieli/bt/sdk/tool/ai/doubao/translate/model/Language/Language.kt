package com.jieli.bt.sdk.tool.ai.doubao.translate.model.Language

import android.content.Context
import android.os.Parcel
import android.os.Parcelable

/**
 * Language
 * @author zqjasonZhong
 * @since 2025/3/25
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 语言
 */
data class Language(val code: String, val nameID: Int): Parcelable {

    constructor(parcel: Parcel) : this(
        parcel.readString() ?: "",
        parcel.readInt()
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(code)
        parcel.writeInt(nameID)
    }

    override fun describeContents(): Int {
        return 0
    }

    companion object CREATOR : Parcelable.Creator<Language> {
        /**
         * 中文(简体)
         */
        const val LANG_ZH = "zh"

        /**
         * 中文(繁体)
         */
        const val LANG_ZH_HANT = "zh-Hant"

        /**
         * 英语
         */
        const val LANG_EN = "en"

        /**
         * 日语
         */
        const val LANG_JA = "ja"


        override fun createFromParcel(parcel: Parcel): Language {
            return Language(parcel)
        }

        override fun newArray(size: Int): Array<Language?> {
            return arrayOfNulls(size)
        }
    }

    fun getName(context: Context): String = try {
        context.getString(nameID)
    } catch (e: Exception) {
        ""
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as Language

        return code == other.code
    }

    override fun hashCode(): Int {
        return code.hashCode()
    }

    override fun toString(): String {
        return "Language(code='$code', nameID=$nameID)"
    }
}
